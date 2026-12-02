// -*- mode: java; c-basic-offset: 2; -*-
// AppQuest additions to App Inventor.
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.server.appquest;

import com.google.appinventor.server.OdeAuthFilter;
import java.io.IOException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * Handles share links of the form {@code /s/<token>}.
 *
 * <p>Opening a link while signed in gives that account the link's access to
 * the project (view or edit) and then opens it. People who are not signed in
 * are sent to sign in first, so a link never exposes student work to the
 * open internet.
 */
public class AqShareServlet extends HttpServlet {
  @Override
  protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
    String path = req.getPathInfo() == null ? "" : req.getPathInfo();
    String token = path.startsWith("/") ? path.substring(1) : path;
    if (!token.matches("[A-Za-z0-9_-]{10,60}")) {
      resp.sendError(HttpServletResponse.SC_NOT_FOUND);
      return;
    }
    OdeAuthFilter.UserInfo info = OdeAuthFilter.getUserInfo(req);
    if (info == null || info.getUserId().isEmpty()) {
      resp.sendRedirect("/login/?redirect=/s/" + token);
      return;
    }
    long[] link = AqDb.get().resolveShareToken(token);
    if (link == null) {
      resp.sendRedirect("/login/?error=That+share+link+is+no+longer+active.");
      return;
    }
    long projectId = link[0];
    int linkLevel = (int) link[1];
    String userId = info.getUserId();
    int current = AqAccess.level(userId, projectId);
    if (current < linkLevel) {
      AqDb.get().grant(projectId, userId, linkLevel, false);
      current = linkLevel;
    }
    // Editors get the project in their own project list; viewers get a
    // read-only tab showing just this project.
    resp.sendRedirect(current >= AqDb.LEVEL_EDIT
        ? "/?aqopen=" + projectId : "/?aqview=" + projectId);
  }
}
