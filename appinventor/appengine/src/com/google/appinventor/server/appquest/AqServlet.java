// -*- mode: java; c-basic-offset: 2; -*-
// AppQuest additions to App Inventor.
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.server.appquest;

import com.google.appinventor.server.OdeAuthFilter;
import com.google.appinventor.server.flags.Flag;
import com.google.appinventor.server.util.PasswordHash;
import java.io.BufferedReader;
import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * JSON endpoints behind the AppQuest pages: sign-in for students and
 * teachers, the teacher dashboard, and project sharing.
 *
 * <p>Mapped at {@code /aq/*}. Every POST must carry the {@code X-AppQuest}
 * header, which a cross-site form cannot send, as protection against
 * cross-site request forgery.
 */
public class AqServlet extends HttpServlet {
  private static final Logger LOG = Logger.getLogger(AqServlet.class.getName());

  /**
   * Controls who can make a teacher account. "open" means anyone; "disabled"
   * means nobody; any other value is a code the new teacher must type in.
   */
  private static final Flag<String> signupCode = Flag.createFlag("appquest.signup.code", "open");

  private static final int MAX_FAILURES = 8;
  private static final long LOCK_MILLIS = 5 * 60 * 1000;
  private static final int MAX_BODY = 256 * 1024;

  /** Failed sign-in counter, so a four digit PIN cannot simply be guessed. */
  private static final ConcurrentHashMap<String, long[]> failures = new ConcurrentHashMap<>();

  /** An error whose message is safe and useful to show in the browser. */
  private static final class ApiError extends Exception {
    final int status;

    ApiError(int status, String message) {
      super(message);
      this.status = status;
    }
  }

  @Override
  protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
    handle(req, resp, null);
  }

  @Override
  protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
    if (req.getHeader("X-AppQuest") == null) {
      resp.sendError(HttpServletResponse.SC_FORBIDDEN);
      return;
    }
    StringBuilder sb = new StringBuilder();
    try (BufferedReader reader = req.getReader()) {
      char[] buf = new char[4096];
      int n;
      while ((n = reader.read(buf)) > 0) {
        sb.append(buf, 0, n);
        if (sb.length() > MAX_BODY) {
          resp.sendError(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
          return;
        }
      }
    }
    JSONObject body;
    try {
      body = sb.length() == 0 ? new JSONObject() : new JSONObject(sb.toString());
    } catch (RuntimeException e) {
      resp.sendError(HttpServletResponse.SC_BAD_REQUEST);
      return;
    }
    handle(req, resp, body);
  }

  private void handle(HttpServletRequest req, HttpServletResponse resp, JSONObject body)
      throws IOException {
    String path = req.getPathInfo() == null ? "" : req.getPathInfo();
    resp.setContentType("application/json; charset=utf-8");
    resp.setHeader("Cache-Control", "no-store");
    try {
      Object result = body == null ? get(path, req) : post(path, req, resp, body);
      resp.getWriter().write(result.toString());
    } catch (ApiError e) {
      resp.setStatus(e.status);
      resp.getWriter().write(new JSONObject().put("error", e.getMessage()).toString());
    } catch (RuntimeException e) {
      LOG.log(Level.WARNING, "AppQuest request failed: " + path, e);
      resp.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
      resp.getWriter().write(
          new JSONObject().put("error", "Something went wrong. Please try again.").toString());
    }
  }

  // ------------------------------------------------------------ routing

  private Object get(String path, HttpServletRequest req) throws ApiError {
    AqDb db = AqDb.get();
    switch (path) {
      case "/config":
        return new JSONObject()
            .put("signup", signupOpen() ? "open"
                : "disabled".equals(signupCode.get()) ? "closed" : "code");
      case "/api/me": {
        JSONObject me = db.describeUser(user(req));
        if (me == null) {
          throw new ApiError(401, "Please sign in.");
        }
        return me;
      }
      case "/api/classes":
        return db.listClasses(teacher(req));
      case "/api/students": {
        long classId = longParam(req, "class");
        ownedClass(teacher(req), classId);
        return db.listStudents(classId);
      }
      case "/api/shared": {
        String me = user(req);
        JSONArray list = db.listSharedWith(me);
        for (int i = 0; i < list.length(); i++) {
          JSONObject project = list.getJSONObject(i);
          project.put("here", new JSONArray(
              AqCollabHub.get().peopleIn(project.getLong("id"), me)));
        }
        return list;
      }
      case "/api/share":
        return shareInfo(user(req), longParam(req, "project"));
      case "/api/project": {
        String me = user(req);
        long projectId = longParam(req, "project");
        int level = AqAccess.level(me, projectId);
        if (level < AqDb.LEVEL_VIEW) {
          throw new ApiError(403, "You do not have access to that project.");
        }
        return db.projectSummary(projectId).put("level", level)
            .put("shared", level < AqDb.LEVEL_OWNER || db.listAccess(projectId).length() > 0);
      }
      default:
        throw new ApiError(404, "Not found.");
    }
  }

  private Object post(String path, HttpServletRequest req, HttpServletResponse resp,
      JSONObject body) throws ApiError {
    AqDb db = AqDb.get();
    switch (path) {
      case "/auth/student":
        return signIn(req, resp, AqDb.studentLogin(text(body, "username", 40),
            text(body, "classCode", 12)), body.optString("pin"),
            "That class code, username and PIN don't match. Check with your teacher.");
      case "/auth/teacher":
        return signIn(req, resp, text(body, "email", 200), body.optString("password"),
            "That email and password don't match.");
      case "/auth/signup":
        return signUp(resp, body);

      case "/api/classes":
        return db.createClass(teacher(req), text(body, "name", 80));
      case "/api/class/rename":
        ownedClass(teacher(req), body.getLong("id"));
        db.renameClass(body.getLong("id"), text(body, "name", 80));
        return ok();
      case "/api/class/delete":
        ownedClass(teacher(req), body.getLong("id"));
        db.deleteClass(body.getLong("id"));
        AqAccess.invalidate();
        return ok();
      case "/api/students": {
        long classId = body.getLong("class");
        String code = ownedClass(teacher(req), classId);
        JSONArray names = body.getJSONArray("names");
        if (names.length() > 200) {
          throw new ApiError(400, "Add at most 200 students at a time.");
        }
        JSONArray created = new JSONArray();
        for (int i = 0; i < names.length(); i++) {
          String name = names.getString(i).trim();
          if (name.isEmpty()) {
            continue;
          }
          if (name.length() > 60) {
            name = name.substring(0, 60);
          }
          String pin = AqDb.randomPin();
          created.put(db.addStudent(classId, code, name, hash(pin)).put("pin", pin));
        }
        return created;
      }
      case "/api/student/pin": {
        long id = ownedStudent(teacher(req), body.getLong("id"));
        String pin = body.optString("pin").trim();
        if (pin.isEmpty()) {
          pin = AqDb.randomPin();
        } else if (pin.length() < 4 || pin.length() > 40) {
          throw new ApiError(400, "A PIN needs at least 4 characters.");
        }
        db.setPasswordHash(id, hash(pin));
        return new JSONObject().put("pin", pin);
      }
      case "/api/student/rename":
        db.renameStudent(ownedStudent(teacher(req), body.getLong("id")), text(body, "name", 60));
        return ok();
      case "/api/student/delete":
        db.deleteStudent(ownedStudent(teacher(req), body.getLong("id")));
        AqAccess.invalidate();
        return ok();

      case "/api/share/add": {
        String me = user(req);
        long projectId = body.getLong("project");
        long otherId = body.getLong("user");
        manageable(me, projectId);
        String other = db.uuidOf(otherId);
        if (other == null || !db.canShareWith(me, otherId)) {
          throw new ApiError(403, "You can only add people from your class this way.");
        }
        db.grant(projectId, other,
            body.optInt("level", AqDb.LEVEL_EDIT) >= AqDb.LEVEL_EDIT
                ? AqDb.LEVEL_EDIT : AqDb.LEVEL_VIEW, true);
        return shareInfo(me, projectId);
      }
      case "/api/share/remove": {
        String me = user(req);
        long projectId = body.getLong("project");
        // user 0 means "me": a collaborator leaving a shared project.
        String other = body.optLong("user") == 0 ? me : db.uuidOf(body.getLong("user"));
        if (other == null) {
          throw new ApiError(404, "That person was not found.");
        }
        if (!other.equals(me)) {
          manageable(me, projectId);
        }
        db.revoke(projectId, other);
        AqCollabHub.get().dropUser(projectId, other);
        return other.equals(me) ? ok() : shareInfo(me, projectId);
      }
      case "/api/share/resetlinks": {
        String me = user(req);
        long projectId = body.getLong("project");
        manageable(me, projectId);
        db.resetShareTokens(projectId);
        return shareInfo(me, projectId);
      }
      default:
        throw new ApiError(404, "Not found.");
    }
  }

  // ------------------------------------------------------------ sign in

  private static void setLoginCookie(HttpServletResponse resp, String uuid, boolean admin) {
    OdeAuthFilter.UserInfo info = new OdeAuthFilter.UserInfo();
    info.setUserId(uuid);
    info.setIsAdmin(admin);
    Cookie cookie = new Cookie("AppInventor", info.buildCookie(false));
    cookie.setPath("/");
    cookie.setHttpOnly(true);
    resp.addCookie(cookie);
  }

  private JSONObject signIn(HttpServletRequest req, HttpServletResponse resp, String login,
      String secret, String mismatch) throws ApiError {
    String key = login.toLowerCase();
    long now = System.currentTimeMillis();
    long[] state = failures.get(key);
    if (state != null && state[0] >= MAX_FAILURES) {
      if (now < state[1]) {
        throw new ApiError(429, "Too many tries. Wait a few minutes, then try again.");
      }
      failures.remove(key);
    }
    String[] record = AqDb.get().findLogin(login);
    boolean valid = false;
    if (record != null && record[1] != null && !record[1].isEmpty()) {
      try {
        valid = PasswordHash.validatePassword(secret, record[1]);
      } catch (Exception e) {
        valid = false;
      }
    }
    if (!valid) {
      if (failures.size() > 50000) {
        failures.clear();
      }
      failures.merge(key, new long[] {1, now + LOCK_MILLIS},
          (old, fresh) -> new long[] {old[0] + 1, now + LOCK_MILLIS});
      throw new ApiError(401, mismatch);
    }
    failures.remove(key);
    setLoginCookie(resp, record[0], "1".equals(record[2]));
    AqDb.get().touchVisited(record[0]);
    return ok();
  }

  private JSONObject signUp(HttpServletResponse resp, JSONObject body) throws ApiError {
    String required = signupCode.get();
    if ("disabled".equals(required)) {
      throw new ApiError(403, "Teacher sign-up is turned off on this site.");
    }
    if (!signupOpen() && !required.equals(body.optString("code").trim())) {
      throw new ApiError(403, "That sign-up code isn't right.");
    }
    String name = text(body, "name", 80);
    String email = text(body, "email", 200).toLowerCase();
    String password = body.optString("password");
    if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
      throw new ApiError(400, "Enter a valid email address.");
    }
    if (password.length() < 8) {
      throw new ApiError(400, "Choose a password with at least 8 characters.");
    }
    try {
      String uuid = AqDb.get().createTeacher(email, name, hash(password));
      setLoginCookie(resp, uuid, AqDb.get().describeUser(uuid).getBoolean("admin"));
    } catch (AqDb.AqException e) {
      throw new ApiError(409, e.getMessage());
    }
    return ok();
  }

  private static boolean signupOpen() {
    String value = signupCode.get().trim();
    return value.isEmpty() || "open".equals(value);
  }

  // ------------------------------------------------------------ sharing

  private JSONObject shareInfo(String me, long projectId) throws ApiError {
    AqDb db = AqDb.get();
    int level = AqAccess.level(me, projectId);
    if (level < AqDb.LEVEL_VIEW) {
      throw new ApiError(403, "You do not have access to that project.");
    }
    JSONObject info = db.projectSummary(projectId).put("level", level);
    if (level >= AqDb.LEVEL_EDIT) {
      info.put("editLink", "/s/" + db.shareToken(projectId, AqDb.LEVEL_EDIT));
      info.put("viewLink", "/s/" + db.shareToken(projectId, AqDb.LEVEL_VIEW));
      info.put("people", db.listAccess(projectId));
      info.put("classmates", db.listClassmates(me));
    }
    return info;
  }

  /** Owners and editors can manage who a project is shared with. */
  private static void manageable(String me, long projectId) throws ApiError {
    if (AqAccess.level(me, projectId) < AqDb.LEVEL_EDIT) {
      throw new ApiError(403, "Only people who can edit this project can share it.");
    }
  }

  // ------------------------------------------------------------ helpers

  private static JSONObject ok() {
    return new JSONObject().put("ok", true);
  }

  private static String hash(String secret) {
    try {
      return PasswordHash.createHash(secret);
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  /** The signed-in user's id, from the same cookie the editor uses. */
  static String user(HttpServletRequest req) throws ApiError {
    OdeAuthFilter.UserInfo info = OdeAuthFilter.getUserInfo(req);
    if (info == null || info.getUserId().isEmpty()) {
      throw new ApiError(401, "Please sign in.");
    }
    return info.getUserId();
  }

  private static String teacher(HttpServletRequest req) throws ApiError {
    String me = user(req);
    if (!AqDb.get().isTeacher(me)) {
      throw new ApiError(403, "This page is for teacher accounts.");
    }
    return me;
  }

  private static String ownedClass(String teacherUuid, long classId) throws ApiError {
    String code = AqDb.get().classCodeIfOwned(teacherUuid, classId);
    if (code == null) {
      throw new ApiError(404, "That class was not found.");
    }
    return code;
  }

  private static long ownedStudent(String teacherUuid, long studentId) throws ApiError {
    if (!AqDb.get().teacherOwnsStudent(teacherUuid, studentId)) {
      throw new ApiError(404, "That student was not found.");
    }
    return studentId;
  }

  private static long longParam(HttpServletRequest req, String name) throws ApiError {
    try {
      return Long.parseLong(req.getParameter(name));
    } catch (RuntimeException e) {
      throw new ApiError(400, "Missing " + name + ".");
    }
  }

  private static String text(JSONObject body, String key, int max) throws ApiError {
    String value = body.optString(key).trim();
    if (value.isEmpty() || value.length() > max) {
      throw new ApiError(400, "Please fill in " + key + ".");
    }
    return value;
  }
}
