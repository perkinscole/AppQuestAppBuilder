// -*- mode: java; c-basic-offset: 2; -*-
// AppQuest additions to App Inventor.
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.server.appquest;

import com.google.appinventor.server.OdeAuthFilter;
import java.io.BufferedReader;
import java.io.IOException;
import javax.servlet.AsyncContext;
import javax.servlet.AsyncEvent;
import javax.servlet.AsyncListener;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.json.JSONObject;

/**
 * Live collaboration channel, mapped at {@code /aq/collab/*}.
 *
 * <p>{@code GET /stream?project=..&client=..} is a server-sent event stream of
 * what the other people in the project are doing; {@code POST /send} publishes
 * this browser's own edits. Plain HTTP is used rather than WebSockets so that
 * it passes through any reverse proxy unchanged.
 */
public class AqCollabServlet extends HttpServlet {
  private static final int MAX_BODY = 2 * 1024 * 1024;

  private static String userId(HttpServletRequest req) {
    OdeAuthFilter.UserInfo info = OdeAuthFilter.getUserInfo(req);
    return info == null || info.getUserId().isEmpty() ? null : info.getUserId();
  }

  @Override
  protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
    String userId = userId(req);
    String clientId = req.getParameter("client");
    final long projectId;
    try {
      projectId = Long.parseLong(req.getParameter("project"));
    } catch (RuntimeException e) {
      resp.sendError(HttpServletResponse.SC_BAD_REQUEST);
      return;
    }
    if (userId == null || clientId == null || !clientId.matches("[A-Za-z0-9]{8,40}")) {
      resp.sendError(HttpServletResponse.SC_UNAUTHORIZED);
      return;
    }
    int level = AqAccess.level(userId, projectId);
    if (level < AqDb.LEVEL_VIEW) {
      resp.sendError(HttpServletResponse.SC_FORBIDDEN);
      return;
    }
    JSONObject me = AqDb.get().describeUser(userId);

    resp.setContentType("text/event-stream");
    resp.setCharacterEncoding("UTF-8");
    resp.setHeader("Cache-Control", "no-store");
    resp.setHeader("X-Accel-Buffering", "no");
    final AsyncContext context = req.startAsync();
    context.setTimeout(0);
    final AqCollabHub hub = AqCollabHub.get();
    final AqCollabHub.Member member = hub.join(projectId, clientId, userId,
        me.getString("name"), level >= AqDb.LEVEL_EDIT, context);
    if (member == null) {
      resp.getWriter().write("data: {\"type\":\"full\"}\n\n");
      context.complete();
      return;
    }
    context.addListener(new AsyncListener() {
      @Override
      public void onComplete(AsyncEvent event) {
        hub.leave(projectId, member);
      }

      @Override
      public void onTimeout(AsyncEvent event) {
        hub.leave(projectId, member);
      }

      @Override
      public void onError(AsyncEvent event) {
        hub.leave(projectId, member);
      }

      @Override
      public void onStartAsync(AsyncEvent event) {
      }
    });
  }

  @Override
  protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
    String userId = userId(req);
    if (userId == null || req.getHeader("X-AppQuest") == null) {
      resp.sendError(HttpServletResponse.SC_UNAUTHORIZED);
      return;
    }
    StringBuilder sb = new StringBuilder();
    try (BufferedReader reader = req.getReader()) {
      char[] buf = new char[8192];
      int n;
      while ((n = reader.read(buf)) > 0) {
        sb.append(buf, 0, n);
        if (sb.length() > MAX_BODY) {
          resp.sendError(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
          return;
        }
      }
    }
    try {
      JSONObject body = new JSONObject(sb.toString());
      long projectId = body.getLong("project");
      if ("leave".equals(body.optString("action"))) {
        // sent with navigator.sendBeacon as the tab closes
        resp.setStatus(HttpServletResponse.SC_NO_CONTENT);
        return;
      }
      // Access may have been taken away since the stream was opened.
      if (AqAccess.level(userId, projectId) < AqDb.LEVEL_VIEW) {
        AqCollabHub.get().dropUser(projectId, userId);
        resp.sendError(HttpServletResponse.SC_FORBIDDEN);
        return;
      }
      boolean known = AqCollabHub.get().relay(projectId, body.getString("client"), userId,
          body.getJSONArray("msgs"));
      resp.setStatus(known ? HttpServletResponse.SC_NO_CONTENT : HttpServletResponse.SC_GONE);
    } catch (RuntimeException e) {
      resp.sendError(HttpServletResponse.SC_BAD_REQUEST);
    }
  }
}
