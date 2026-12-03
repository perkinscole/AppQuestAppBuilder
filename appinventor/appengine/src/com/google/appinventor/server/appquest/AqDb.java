// -*- mode: java; c-basic-offset: 2; -*-
// AppQuest additions to App Inventor.
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.server.appquest;

import com.google.appinventor.server.flags.Flag;
import com.mchange.v2.c3p0.ComboPooledDataSource;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Database access for the AppQuest features that sit on top of the stock App
 * Inventor schema: teachers, classes, student accounts, per-project access
 * grants and share links.
 *
 * <p>All tables are prefixed with {@code aq_} and reference the stock
 * {@code account} and {@code project} tables, so removing AppQuest is a matter
 * of dropping these tables.
 */
public final class AqDb {
  private static final Logger LOG = Logger.getLogger(AqDb.class.getName());

  public static final int LEVEL_NONE = 0;
  public static final int LEVEL_VIEW = 1;
  public static final int LEVEL_EDIT = 2;
  public static final int LEVEL_OWNER = 3;

  private static final Flag<String> jdbcUrl = Flag.createFlag("jdbc.url", null);
  private static final Flag<String> jdbcUser = Flag.createFlag("jdbc.user", null);
  private static final Flag<String> jdbcPassword = Flag.createFlag("jdbc.password", null);

  // No 0/O, 1/I/L so codes survive being read off a whiteboard.
  private static final String CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
  private static final SecureRandom RANDOM = new SecureRandom();

  private static AqDb instance;

  private final ComboPooledDataSource pool;

  /** Result of an access lookup. */
  public static final class Access {
    public final String ownerUuid;
    public final int level;

    Access(String ownerUuid, int level) {
      this.ownerUuid = ownerUuid;
      this.level = level;
    }
  }

  /** Thrown for problems the caller should show to the person using the site. */
  public static final class AqException extends Exception {
    public AqException(String message) {
      super(message);
    }
  }

  public static synchronized AqDb get() {
    if (instance == null) {
      instance = new AqDb();
    }
    return instance;
  }

  private AqDb() {
    pool = new ComboPooledDataSource();
    pool.setJdbcUrl(jdbcUrl.get());
    pool.setUser(jdbcUser.get());
    pool.setPassword(jdbcPassword.get());
    pool.setMinPoolSize(1);
    pool.setInitialPoolSize(1);
    pool.setMaxPoolSize(6);
    pool.setMaxConnectionAge(600);
    createSchema();
  }

  private void createSchema() {
    try (Connection conn = pool.getConnection(); Statement stmt = conn.createStatement()) {
      stmt.execute("CREATE TABLE IF NOT EXISTS aq_teacher ("
          + " accountId BIGINT PRIMARY KEY REFERENCES account ON DELETE CASCADE,"
          + " displayName TEXT NOT NULL)");
      stmt.execute("CREATE TABLE IF NOT EXISTS aq_class ("
          + " id BIGSERIAL PRIMARY KEY,"
          + " teacherId BIGINT NOT NULL REFERENCES account ON DELETE CASCADE,"
          + " name TEXT NOT NULL,"
          + " code TEXT UNIQUE NOT NULL,"
          + " created TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP)");
      stmt.execute("CREATE TABLE IF NOT EXISTS aq_student ("
          + " accountId BIGINT PRIMARY KEY REFERENCES account ON DELETE CASCADE,"
          + " classId BIGINT NOT NULL REFERENCES aq_class ON DELETE CASCADE,"
          + " username TEXT NOT NULL,"
          + " displayName TEXT NOT NULL,"
          + " UNIQUE (classId, username))");
      stmt.execute("CREATE TABLE IF NOT EXISTS aq_access ("
          + " projectId BIGINT NOT NULL REFERENCES project ON DELETE CASCADE,"
          + " accountId BIGINT NOT NULL REFERENCES account ON DELETE CASCADE,"
          + " level SMALLINT NOT NULL,"
          + " PRIMARY KEY (projectId, accountId))");
      stmt.execute("CREATE INDEX IF NOT EXISTS aq_access_account ON aq_access (accountId)");
      stmt.execute("CREATE TABLE IF NOT EXISTS aq_sharelink ("
          + " token TEXT PRIMARY KEY,"
          + " projectId BIGINT NOT NULL REFERENCES project ON DELETE CASCADE,"
          + " level SMALLINT NOT NULL,"
          + " UNIQUE (projectId, level))");
    } catch (SQLException e) {
      throw new RuntimeException("AppQuest schema setup failed", e);
    }
  }

  // ---------------------------------------------------------------- helpers

  private static String randomCode(int length) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < length; i++) {
      sb.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
    }
    return sb.toString();
  }

  private static final String[] NICK_FIRST = {
      "Swift", "Brave", "Clever", "Sunny", "Lucky", "Mighty", "Jolly", "Cosmic", "Speedy",
      "Quiet", "Bright", "Bold", "Calm", "Daring", "Eager", "Fuzzy", "Gentle", "Happy",
      "Nimble", "Proud", "Rapid", "Shiny", "Silver", "Golden", "Witty", "Zippy", "Breezy",
      "Crafty", "Dizzy", "Frosty", "Glowing", "Humble", "Icy", "Jazzy", "Keen", "Lively",
      "Mellow", "Noble", "Peppy", "Quirky"};
  private static final String[] NICK_SECOND = {
      "Otter", "Falcon", "Panda", "Tiger", "Koala", "Dolphin", "Fox", "Owl", "Lynx", "Heron",
      "Badger", "Beaver", "Bison", "Cobra", "Crane", "Eagle", "Gecko", "Hawk", "Ibis",
      "Jaguar", "Lemur", "Moose", "Narwhal", "Orca", "Puffin", "Quail", "Raven", "Seal",
      "Toucan", "Turtle", "Walrus", "Wombat", "Yak", "Zebra", "Comet", "Rocket", "Pixel",
      "Robot", "Maple", "Pebble"};

  /** A made-up name such as "SwiftOtter42", so accounts never carry a real one. */
  public static String randomNickname() {
    return NICK_FIRST[RANDOM.nextInt(NICK_FIRST.length)]
        + NICK_SECOND[RANDOM.nextInt(NICK_SECOND.length)] + (10 + RANDOM.nextInt(90));
  }

  public static String randomPin() {
    return String.format("%04d", RANDOM.nextInt(10000));
  }

  private static String randomToken() {
    byte[] bytes = new byte[18];
    RANDOM.nextBytes(bytes);
    return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  /** The login name stored in account.email for a student. */
  public static String studentLogin(String username, String classCode) {
    return username.toLowerCase() + "@" + classCode.toLowerCase();
  }

  private long accountId(Connection conn, String uuid) throws SQLException {
    try (PreparedStatement ps =
        conn.prepareStatement("SELECT id FROM account WHERE uuid = ?::UUID")) {
      ps.setString(1, uuid);
      ResultSet rs = ps.executeQuery();
      return rs.next() ? rs.getLong(1) : 0;
    }
  }

  /** The uuid the rest of App Inventor knows an account by, or null. */
  public String uuidOf(long accountId) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps =
            conn.prepareStatement("SELECT uuid FROM account WHERE id = ?")) {
      ps.setLong(1, accountId);
      ResultSet rs = ps.executeQuery();
      return rs.next() ? rs.getString(1) : null;
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  private RuntimeException fail(SQLException e) {
    LOG.log(Level.SEVERE, "AppQuest database error", e);
    return new RuntimeException("Database error", e);
  }

  // ---------------------------------------------------------------- accounts

  /** Login record: uuid, password hash and admin flag for a login name. */
  public String[] findLogin(String login) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT uuid, password, isAdmin FROM account WHERE lower(email) = lower(?)")) {
      ps.setString(1, login);
      ResultSet rs = ps.executeQuery();
      if (!rs.next()) {
        return null;
      }
      return new String[] {rs.getString(1), rs.getString(2), rs.getBoolean(3) ? "1" : "0"};
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  public void touchVisited(String uuid) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "UPDATE account SET visited = CURRENT_TIMESTAMP WHERE uuid = ?::UUID")) {
      ps.setString(1, uuid);
      ps.executeUpdate();
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  /**
   * Creates a teacher account. The very first account on a fresh server is
   * also made a site admin so that someone can reset teacher passwords.
   */
  public String createTeacher(String email, String displayName, String passwordHash)
      throws AqException {
    try (Connection conn = pool.getConnection()) {
      conn.setAutoCommit(false);
      try {
        boolean first;
        try (Statement st = conn.createStatement()) {
          ResultSet rs = st.executeQuery("SELECT NOT EXISTS (SELECT 1 FROM aq_teacher)");
          rs.next();
          first = rs.getBoolean(1);
        }
        String uuid = UUID.randomUUID().toString();
        long id;
        try (PreparedStatement ps = conn.prepareStatement(
            "INSERT INTO account (uuid, email, password, tosAccepted, isAdmin, account_created)"
                + " VALUES (?::UUID, ?, ?, TRUE, ?, CURRENT_TIMESTAMP) RETURNING id")) {
          ps.setString(1, uuid);
          ps.setString(2, email);
          ps.setString(3, passwordHash);
          ps.setBoolean(4, first);
          ResultSet rs = ps.executeQuery();
          rs.next();
          id = rs.getLong(1);
        }
        try (PreparedStatement ps = conn.prepareStatement(
            "INSERT INTO aq_teacher (accountId, displayName) VALUES (?, ?)")) {
          ps.setLong(1, id);
          ps.setString(2, displayName);
          ps.executeUpdate();
        }
        conn.commit();
        return uuid;
      } catch (SQLException e) {
        conn.rollback();
        if ("23505".equals(e.getSQLState())) {
          throw new AqException("An account with that email already exists.");
        }
        throw e;
      }
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  /** Describes the signed-in person for the browser UI. */
  public JSONObject describeUser(String uuid) {
    JSONObject me = new JSONObject();
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT a.email, a.isAdmin, t.displayName AS tname, s.displayName AS sname,"
                + " s.username, c.name AS cname, c.code"
                + " FROM account a"
                + " LEFT JOIN aq_teacher t ON t.accountId = a.id"
                + " LEFT JOIN aq_student s ON s.accountId = a.id"
                + " LEFT JOIN aq_class c ON c.id = s.classId"
                + " WHERE a.uuid = ?::UUID")) {
      ps.setString(1, uuid);
      ResultSet rs = ps.executeQuery();
      if (!rs.next()) {
        return null;
      }
      String tname = rs.getString("tname");
      String sname = rs.getString("sname");
      me.put("login", rs.getString("email"));
      me.put("admin", rs.getBoolean("isAdmin"));
      me.put("role", tname != null ? "teacher" : sname != null ? "student" : "user");
      me.put("name", tname != null ? tname : sname != null ? sname : rs.getString("email"));
      if (sname != null) {
        me.put("className", rs.getString("cname"));
        me.put("classCode", rs.getString("code"));
      }
      return me;
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  public boolean isTeacher(String uuid) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT 1 FROM aq_teacher t JOIN account a ON a.id = t.accountId"
                + " WHERE a.uuid = ?::UUID")) {
      ps.setString(1, uuid);
      return ps.executeQuery().next();
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  // ---------------------------------------------------------------- classes

  public JSONObject createClass(String teacherUuid, String name) {
    try (Connection conn = pool.getConnection()) {
      long teacherId = accountId(conn, teacherUuid);
      for (int attempt = 0; ; attempt++) {
        String code = randomCode(6);
        try (PreparedStatement ps = conn.prepareStatement(
            "INSERT INTO aq_class (teacherId, name, code) VALUES (?, ?, ?) RETURNING id")) {
          ps.setLong(1, teacherId);
          ps.setString(2, name);
          ps.setString(3, code);
          ResultSet rs = ps.executeQuery();
          rs.next();
          return new JSONObject().put("id", rs.getLong(1)).put("name", name).put("code", code);
        } catch (SQLException e) {
          if (!"23505".equals(e.getSQLState()) || attempt > 5) {
            throw e;
          }
        }
      }
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  public JSONArray listClasses(String teacherUuid) {
    JSONArray out = new JSONArray();
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT c.id, c.name, c.code,"
                + " (SELECT count(*) FROM aq_student s WHERE s.classId = c.id) AS students"
                + " FROM aq_class c JOIN account a ON a.id = c.teacherId"
                + " WHERE a.uuid = ?::UUID ORDER BY c.created")) {
      ps.setString(1, teacherUuid);
      ResultSet rs = ps.executeQuery();
      while (rs.next()) {
        out.put(new JSONObject().put("id", rs.getLong("id")).put("name", rs.getString("name"))
            .put("code", rs.getString("code")).put("students", rs.getInt("students")));
      }
      return out;
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  /** Returns the class code if the class belongs to the teacher, else null. */
  public String classCodeIfOwned(String teacherUuid, long classId) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT c.code FROM aq_class c JOIN account a ON a.id = c.teacherId"
                + " WHERE c.id = ? AND a.uuid = ?::UUID")) {
      ps.setLong(1, classId);
      ps.setString(2, teacherUuid);
      ResultSet rs = ps.executeQuery();
      return rs.next() ? rs.getString(1) : null;
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  public void renameClass(long classId, String name) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps =
            conn.prepareStatement("UPDATE aq_class SET name = ? WHERE id = ?")) {
      ps.setString(1, name);
      ps.setLong(2, classId);
      ps.executeUpdate();
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  /** Deletes a class along with its student accounts and their projects. */
  public void deleteClass(long classId) {
    try (Connection conn = pool.getConnection()) {
      conn.setAutoCommit(false);
      try (PreparedStatement ps = conn.prepareStatement(
          "DELETE FROM account WHERE id IN (SELECT accountId FROM aq_student WHERE classId = ?)")) {
        ps.setLong(1, classId);
        ps.executeUpdate();
      }
      try (PreparedStatement ps = conn.prepareStatement("DELETE FROM aq_class WHERE id = ?")) {
        ps.setLong(1, classId);
        ps.executeUpdate();
      }
      conn.commit();
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  // ---------------------------------------------------------------- students

  private static String baseUsername(String displayName) {
    String base = displayName.trim().toLowerCase().replaceAll("[^a-z0-9]+", "");
    if (base.isEmpty()) {
      base = "student";
    }
    return base.length() > 20 ? base.substring(0, 20) : base;
  }

  /**
   * Adds a student to a class, picking a unique username from the display name.
   * Returns the new student's record including the username.
   */
  public JSONObject addStudent(long classId, String classCode, String displayName,
      String passwordHash) {
    String base = baseUsername(displayName);
    try (Connection conn = pool.getConnection()) {
      conn.setAutoCommit(false);
      for (int n = 1; ; n++) {
        String username = n == 1 ? base : base + n;
        try (PreparedStatement ps = conn.prepareStatement(
            "SELECT 1 FROM aq_student WHERE classId = ? AND username = ?")) {
          ps.setLong(1, classId);
          ps.setString(2, username);
          if (ps.executeQuery().next()) {
            continue;
          }
        }
        String uuid = UUID.randomUUID().toString();
        long id;
        try (PreparedStatement ps = conn.prepareStatement(
            "INSERT INTO account (uuid, email, password, tosAccepted, account_created)"
                + " VALUES (?::UUID, ?, ?, TRUE, CURRENT_TIMESTAMP) RETURNING id")) {
          ps.setString(1, uuid);
          ps.setString(2, studentLogin(username, classCode));
          ps.setString(3, passwordHash);
          ResultSet rs = ps.executeQuery();
          rs.next();
          id = rs.getLong(1);
        }
        try (PreparedStatement ps = conn.prepareStatement(
            "INSERT INTO aq_student (accountId, classId, username, displayName)"
                + " VALUES (?, ?, ?, ?)")) {
          ps.setLong(1, id);
          ps.setLong(2, classId);
          ps.setString(3, username);
          ps.setString(4, displayName.trim());
          ps.executeUpdate();
        }
        conn.commit();
        return new JSONObject().put("id", id).put("username", username)
            .put("name", displayName.trim());
      }
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  public JSONArray listStudents(long classId) {
    JSONArray out = new JSONArray();
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT s.accountId, s.username, s.displayName,"
                + " extract(epoch FROM a.visited) * 1000 AS visited"
                + " FROM aq_student s JOIN account a ON a.id = s.accountId"
                + " WHERE s.classId = ? ORDER BY lower(s.displayName)");
        PreparedStatement pp = conn.prepareStatement(
            "SELECT p.id, p.name, extract(epoch FROM p.modifiedDate) * 1000 AS modified"
                + " FROM project p JOIN aq_student s ON s.accountId = p.userId"
                + " WHERE s.classId = ? AND p.userId = ? ORDER BY p.modifiedDate DESC")) {
      ps.setLong(1, classId);
      ResultSet rs = ps.executeQuery();
      while (rs.next()) {
        JSONArray projects = new JSONArray();
        pp.setLong(1, classId);
        pp.setLong(2, rs.getLong("accountId"));
        ResultSet prs = pp.executeQuery();
        while (prs.next()) {
          projects.put(new JSONObject().put("id", prs.getLong("id"))
              .put("name", prs.getString("name")).put("modified", prs.getLong("modified")));
        }
        out.put(new JSONObject().put("id", rs.getLong("accountId"))
            .put("username", rs.getString("username")).put("name", rs.getString("displayName"))
            .put("lastSeen", rs.getLong("visited")).put("projects", projects));
      }
      return out;
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  /** True when the student account belongs to a class owned by the teacher. */
  public boolean teacherOwnsStudent(String teacherUuid, long studentAccountId) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT 1 FROM aq_student s JOIN aq_class c ON c.id = s.classId"
                + " JOIN account a ON a.id = c.teacherId"
                + " WHERE s.accountId = ? AND a.uuid = ?::UUID")) {
      ps.setLong(1, studentAccountId);
      ps.setString(2, teacherUuid);
      return ps.executeQuery().next();
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  public void setPasswordHash(long accountId, String passwordHash) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps =
            conn.prepareStatement("UPDATE account SET password = ? WHERE id = ?")) {
      ps.setString(1, passwordHash);
      ps.setLong(2, accountId);
      ps.executeUpdate();
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  public void renameStudent(long accountId, String displayName) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "UPDATE aq_student SET displayName = ? WHERE accountId = ?")) {
      ps.setString(1, displayName);
      ps.setLong(2, accountId);
      ps.executeUpdate();
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  /** Deletes a student account and, by cascade, all of that student's projects. */
  public void deleteStudent(long accountId) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "DELETE FROM account WHERE id = ? AND id IN (SELECT accountId FROM aq_student)")) {
      ps.setLong(1, accountId);
      ps.executeUpdate();
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  // ---------------------------------------------------------------- access

  /**
   * Works out what the given user may do with a project: owners get
   * LEVEL_OWNER, people the project was shared with get the level they were
   * granted, and a teacher can view projects owned by students in their
   * classes. Returns null if the project does not exist.
   */
  public Access lookupAccess(String userUuid, long projectId) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT o.uuid AS owner, o.id = me.id AS isOwner,"
                + " COALESCE((SELECT x.level FROM aq_access x"
                + "   WHERE x.projectId = p.id AND x.accountId = me.id), 0) AS granted,"
                + " EXISTS (SELECT 1 FROM aq_student s JOIN aq_class c ON c.id = s.classId"
                + "   WHERE s.accountId = o.id AND c.teacherId = me.id) AS isTeacher"
                + " FROM project p JOIN account o ON o.id = p.userId, account me"
                + " WHERE p.id = ? AND me.uuid = ?::UUID")) {
      ps.setLong(1, projectId);
      ps.setString(2, userUuid);
      ResultSet rs = ps.executeQuery();
      if (!rs.next()) {
        return null;
      }
      int level = rs.getInt("granted");
      if (rs.getBoolean("isOwner")) {
        level = LEVEL_OWNER;
      } else if (rs.getBoolean("isTeacher")) {
        level = Math.max(level, LEVEL_VIEW);
      }
      return new Access(rs.getString("owner"), level);
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  /** Projects other people have shared with this user for editing. */
  public List<Long> sharedProjectIds(String userUuid) {
    List<Long> out = new ArrayList<>();
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT x.projectId FROM aq_access x JOIN account a ON a.id = x.accountId"
                + " WHERE a.uuid = ?::UUID AND x.level >= " + LEVEL_EDIT)) {
      ps.setString(1, userUuid);
      ResultSet rs = ps.executeQuery();
      while (rs.next()) {
        out.add(rs.getLong(1));
      }
      return out;
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  public void grant(long projectId, String userUuid, int level, boolean allowDowngrade) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "INSERT INTO aq_access (projectId, accountId, level)"
                + " SELECT ?, id, ? FROM account WHERE uuid = ?::UUID"
                + " ON CONFLICT (projectId, accountId) DO UPDATE SET level = "
                + (allowDowngrade ? "EXCLUDED.level"
                    : "GREATEST(aq_access.level, EXCLUDED.level)"))) {
      ps.setLong(1, projectId);
      ps.setInt(2, level);
      ps.setString(3, userUuid);
      ps.executeUpdate();
    } catch (SQLException e) {
      throw fail(e);
    }
    AqAccess.invalidate();
  }

  public void revoke(long projectId, String userUuid) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "DELETE FROM aq_access WHERE projectId = ? AND accountId ="
                + " (SELECT id FROM account WHERE uuid = ?::UUID)")) {
      ps.setLong(1, projectId);
      ps.setString(2, userUuid);
      ps.executeUpdate();
    } catch (SQLException e) {
      throw fail(e);
    }
    AqAccess.invalidate();
  }

  /** People a project has been shared with. */
  public JSONArray listAccess(long projectId) {
    JSONArray out = new JSONArray();
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT a.id, a.email, x.level, COALESCE(s.displayName, t.displayName) AS name"
                + " FROM aq_access x JOIN account a ON a.id = x.accountId"
                + " LEFT JOIN aq_student s ON s.accountId = a.id"
                + " LEFT JOIN aq_teacher t ON t.accountId = a.id"
                + " WHERE x.projectId = ? ORDER BY lower(a.email)")) {
      ps.setLong(1, projectId);
      ResultSet rs = ps.executeQuery();
      while (rs.next()) {
        String name = rs.getString("name");
        out.put(new JSONObject().put("user", rs.getLong("id"))
            .put("login", rs.getString("email"))
            .put("name", name != null ? name : rs.getString("email"))
            .put("level", rs.getInt("level")));
      }
      return out;
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  /** Projects other people have shared with this user, newest first. */
  public JSONArray listSharedWith(String userUuid) {
    JSONArray out = new JSONArray();
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT p.id, p.name, x.level, o.email,"
                + " COALESCE(s.displayName, t.displayName) AS owner,"
                + " EXTRACT(EPOCH FROM p.modifiedDate) * 1000 AS modified"
                + " FROM aq_access x JOIN account me ON me.id = x.accountId"
                + " JOIN project p ON p.id = x.projectId JOIN account o ON o.id = p.userId"
                + " LEFT JOIN aq_student s ON s.accountId = o.id"
                + " LEFT JOIN aq_teacher t ON t.accountId = o.id"
                + " WHERE me.uuid = ?::UUID AND o.id <> me.id AND NOT p.trashflag"
                + " AND x.level >= " + LEVEL_VIEW + " ORDER BY p.modifiedDate DESC")) {
      ps.setString(1, userUuid);
      ResultSet rs = ps.executeQuery();
      while (rs.next()) {
        String owner = rs.getString("owner");
        out.put(new JSONObject().put("id", rs.getLong("id")).put("name", rs.getString("name"))
            .put("owner", owner != null ? owner : rs.getString("email"))
            .put("canEdit", rs.getInt("level") >= LEVEL_EDIT)
            .put("modified", rs.getLong("modified")));
      }
      return out;
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  /** Classmates of a student (or the students of a teacher) for the share picker. */
  public JSONArray listClassmates(String userUuid) {
    JSONArray out = new JSONArray();
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT a.id, s.displayName, s.username, c.name AS cname"
                + " FROM aq_student s JOIN account a ON a.id = s.accountId"
                + " JOIN aq_class c ON c.id = s.classId, account me"
                + " WHERE me.uuid = ?::UUID AND a.id <> me.id AND (c.teacherId = me.id"
                + "   OR c.id IN (SELECT classId FROM aq_student WHERE accountId = me.id))"
                + " ORDER BY c.name, lower(s.displayName)")) {
      ps.setString(1, userUuid);
      ResultSet rs = ps.executeQuery();
      while (rs.next()) {
        out.put(new JSONObject().put("user", rs.getLong("id"))
            .put("name", rs.getString("displayName")).put("username", rs.getString("username"))
            .put("className", rs.getString("cname")));
      }
      return out;
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  /**
   * True if {@code userUuid} may share a project directly with
   * {@code otherUuid}: they are classmates, or one teaches the other.
   */
  public boolean canShareWith(String userUuid, long otherId) {
    JSONArray mates = listClassmates(userUuid);
    for (int i = 0; i < mates.length(); i++) {
      if (mates.getJSONObject(i).getLong("user") == otherId) {
        return true;
      }
    }
    // A student may also share with their own teacher.
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT 1 FROM aq_student s JOIN aq_class c ON c.id = s.classId"
                + " JOIN account me ON me.id = s.accountId"
                + " JOIN account t ON t.id = c.teacherId"
                + " WHERE me.uuid = ?::UUID AND t.id = ?")) {
      ps.setString(1, userUuid);
      ps.setLong(2, otherId);
      return ps.executeQuery().next();
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  // ---------------------------------------------------------------- links

  /** Returns the share token for a project at the given level, creating it if needed. */
  public String shareToken(long projectId, int level) {
    try (Connection conn = pool.getConnection()) {
      try (PreparedStatement ps = conn.prepareStatement(
          "INSERT INTO aq_sharelink (token, projectId, level) VALUES (?, ?, ?)"
              + " ON CONFLICT (projectId, level) DO NOTHING")) {
        ps.setString(1, randomToken());
        ps.setLong(2, projectId);
        ps.setInt(3, level);
        ps.executeUpdate();
      }
      try (PreparedStatement ps = conn.prepareStatement(
          "SELECT token FROM aq_sharelink WHERE projectId = ? AND level = ?")) {
        ps.setLong(1, projectId);
        ps.setInt(2, level);
        ResultSet rs = ps.executeQuery();
        rs.next();
        return rs.getString(1);
      }
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  /** Turns off existing links for a project; new ones are made on demand. */
  public void resetShareTokens(long projectId) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps =
            conn.prepareStatement("DELETE FROM aq_sharelink WHERE projectId = ?")) {
      ps.setLong(1, projectId);
      ps.executeUpdate();
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  /** Returns {projectId, level} for a share token, or null. */
  public long[] resolveShareToken(String token) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT projectId, level FROM aq_sharelink WHERE token = ?")) {
      ps.setString(1, token);
      ResultSet rs = ps.executeQuery();
      return rs.next() ? new long[] {rs.getLong(1), rs.getInt(2)} : null;
    } catch (SQLException e) {
      throw fail(e);
    }
  }

  /** Name of a project plus its owner's display name, for share pages and the viewer. */
  public JSONObject projectSummary(long projectId) {
    try (Connection conn = pool.getConnection();
        PreparedStatement ps = conn.prepareStatement(
            "SELECT p.name, a.email, COALESCE(s.displayName, t.displayName) AS owner"
                + " FROM project p JOIN account a ON a.id = p.userId"
                + " LEFT JOIN aq_student s ON s.accountId = a.id"
                + " LEFT JOIN aq_teacher t ON t.accountId = a.id WHERE p.id = ?")) {
      ps.setLong(1, projectId);
      ResultSet rs = ps.executeQuery();
      if (!rs.next()) {
        return null;
      }
      String owner = rs.getString("owner");
      return new JSONObject().put("id", projectId).put("name", rs.getString("name"))
          .put("owner", owner != null ? owner : rs.getString("email"));
    } catch (SQLException e) {
      throw fail(e);
    }
  }
}
