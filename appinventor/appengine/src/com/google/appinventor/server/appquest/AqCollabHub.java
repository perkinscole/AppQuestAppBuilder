// -*- mode: java; c-basic-offset: 2; -*-
// AppQuest additions to App Inventor.
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.server.appquest;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.servlet.AsyncContext;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Relays live editing messages between the browsers that have the same
 * project open. One "room" per project; everything is held in memory, so this
 * assumes a single web server process.
 *
 * <p>The hub does not interpret edits. Each browser applies the edits it
 * receives to its own copy of the project and saves through the normal
 * App Inventor save path, so the database always holds a complete project.
 */
public final class AqCollabHub {
  private static final AqCollabHub INSTANCE = new AqCollabHub();
  private static final int MAX_MEMBERS = 40;

  /** One open editor tab. */
  static final class Member {
    final String clientId;
    final String userUuid;
    final String name;
    final int color;
    final boolean canEdit;
    final AsyncContext context;
    final long joined = System.currentTimeMillis();
    String where = "";

    Member(String clientId, String userUuid, String name, int color, boolean canEdit,
        AsyncContext context) {
      this.clientId = clientId;
      this.userUuid = userUuid;
      this.name = name;
      this.color = color;
      this.canEdit = canEdit;
      this.context = context;
    }

    JSONObject describe() {
      return new JSONObject().put("id", clientId).put("name", name).put("color", color)
          .put("canEdit", canEdit).put("where", where).put("joined", joined);
    }

    /** Writes one server-sent event; returns false if the browser has gone. */
    synchronized boolean send(String data) {
      try {
        PrintWriter out = context.getResponse().getWriter();
        out.write(data);
        out.flush();
        return !out.checkError();
      } catch (IOException | RuntimeException e) {
        return false;
      }
    }
  }

  private static final class Room {
    final Map<String, Member> members = new HashMap<>();
    long seq = 0;
  }

  private final Map<Long, Room> rooms = new HashMap<>();
  private final ScheduledExecutorService pinger = Executors.newSingleThreadScheduledExecutor(r -> {
    Thread t = new Thread(r, "appquest-collab-ping");
    t.setDaemon(true);
    return t;
  });

  private AqCollabHub() {
    // Comment lines keep proxies from closing idle streams and let us notice
    // browsers that vanished without closing the connection.
    pinger.scheduleAtFixedRate(this::pingAll, 20, 20, TimeUnit.SECONDS);
  }

  public static AqCollabHub get() {
    return INSTANCE;
  }

  private static String event(JSONObject message) {
    return "data: " + message.toString() + "\n\n";
  }

  /** Adds a browser tab to a project's room, or returns null if the room is full. */
  Member join(long projectId, String clientId, String userUuid, String name, boolean canEdit,
      AsyncContext context) {
    Member member;
    Member replaced;
    List<Member> others;
    JSONArray roster = new JSONArray();
    synchronized (this) {
      Room room = rooms.computeIfAbsent(projectId, id -> new Room());
      replaced = room.members.remove(clientId);
      if (room.members.size() >= MAX_MEMBERS) {
        return null;
      }
      boolean[] used = new boolean[MAX_MEMBERS + 1];
      for (Member m : room.members.values()) {
        used[m.color] = true;
      }
      int color = 0;
      while (used[color]) {
        color++;
      }
      member = new Member(clientId, userUuid, name, color, canEdit, context);
      others = new ArrayList<>(room.members.values());
      room.members.put(clientId, member);
      for (Member m : room.members.values()) {
        roster.put(m.describe());
      }
    }
    if (replaced != null) {
      complete(replaced);
    }
    member.send("retry: 2000\n" + event(new JSONObject().put("type", "hello")
        .put("you", clientId).put("members", roster)));
    String joined = event(new JSONObject().put("type", "join").put("member", member.describe()));
    for (Member other : others) {
      deliver(projectId, other, joined);
    }
    return member;
  }

  /** Removes a tab and tells everyone else. Safe to call more than once. */
  void leave(long projectId, Member member) {
    List<Member> others;
    synchronized (this) {
      Room room = rooms.get(projectId);
      if (room == null || room.members.get(member.clientId) != member) {
        return;
      }
      room.members.remove(member.clientId);
      if (room.members.isEmpty()) {
        rooms.remove(projectId);
      }
      others = new ArrayList<>(room.members.values());
    }
    complete(member);
    String left = event(new JSONObject().put("type", "leave").put("id", member.clientId));
    for (Member other : others) {
      deliver(projectId, other, left);
    }
  }

  /**
   * Relays messages from one tab to the others in the room. Returns false if
   * the sender is not in the room (for instance after a server restart), in
   * which case the browser reconnects.
   */
  boolean relay(long projectId, String clientId, String userUuid, JSONArray messages) {
    List<Member> others;
    List<String> events = new ArrayList<>();
    synchronized (this) {
      Room room = rooms.get(projectId);
      Member sender = room == null ? null : room.members.get(clientId);
      if (sender == null || !sender.userUuid.equals(userUuid)) {
        return false;
      }
      for (int i = 0; i < messages.length(); i++) {
        JSONObject message = messages.getJSONObject(i);
        String type = message.optString("type");
        boolean presence = "where".equals(type) || "sync-request".equals(type);
        if (!presence && !sender.canEdit) {
          continue;  // viewers can watch but not change anything
        }
        if ("where".equals(type)) {
          sender.where = message.optString("where");
        }
        message.put("from", clientId).put("seq", ++room.seq);
        events.add(event(message));
      }
      others = new ArrayList<>(room.members.values());
      others.remove(sender);
    }
    for (Member other : others) {
      for (String e : events) {
        if (!deliver(projectId, other, e)) {
          break;
        }
      }
    }
    return true;
  }

  /** Names of the people who have a project open right now, other than one user. */
  public synchronized List<String> peopleIn(long projectId, String exceptUuid) {
    List<String> names = new ArrayList<>();
    Room room = rooms.get(projectId);
    if (room != null) {
      for (Member m : room.members.values()) {
        if (!m.userUuid.equals(exceptUuid) && !names.contains(m.name)) {
          names.add(m.name);
        }
      }
    }
    return names;
  }

  /** Disconnects a user from a project, used when their access is taken away. */
  public void dropUser(long projectId, String userUuid) {
    List<Member> dropped = new ArrayList<>();
    synchronized (this) {
      Room room = rooms.get(projectId);
      if (room != null) {
        for (Member m : room.members.values()) {
          if (m.userUuid.equals(userUuid)) {
            dropped.add(m);
          }
        }
      }
    }
    for (Member m : dropped) {
      m.send(event(new JSONObject().put("type", "revoked")));
      leave(projectId, m);
    }
  }

  private boolean deliver(long projectId, Member member, String data) {
    if (member.send(data)) {
      return true;
    }
    leave(projectId, member);
    return false;
  }

  private void pingAll() {
    Map<Member, Long> all = new HashMap<>();
    synchronized (this) {
      for (Map.Entry<Long, Room> entry : rooms.entrySet()) {
        for (Member m : entry.getValue().members.values()) {
          all.put(m, entry.getKey());
        }
      }
    }
    for (Map.Entry<Member, Long> entry : all.entrySet()) {
      deliver(entry.getValue(), entry.getKey(), ": ping\n\n");
    }
  }

  private static void complete(Member member) {
    try {
      member.context.complete();
    } catch (RuntimeException e) {
      // already finished
    }
  }
}
