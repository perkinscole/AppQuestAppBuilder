// -*- mode: java; c-basic-offset: 2; -*-
// AppQuest additions to App Inventor.
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.server.appquest;

import com.google.appinventor.server.storage.UnauthorizedAccessException;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Decides whether a user may read or change a project they do not own.
 *
 * <p>Stock App Inventor assumes every project is touched only by its owner,
 * and keys all storage on (owner, project). To let several people work on one
 * project we translate "user X wants project P" into "owner of P", after
 * checking X has been given enough access.
 */
public final class AqAccess {
  private static final long CACHE_MILLIS = 5000;

  private static final class Entry {
    final AqDb.Access access;
    final long expires;

    Entry(AqDb.Access access) {
      this.access = access;
      this.expires = System.currentTimeMillis() + CACHE_MILLIS;
    }
  }

  private static final ConcurrentHashMap<String, Entry> cache = new ConcurrentHashMap<>();

  private AqAccess() {
  }

  static void invalidate() {
    cache.clear();
  }

  /** Looks up access, returning null if the project (or user) does not exist. */
  public static AqDb.Access lookup(String userId, long projectId) {
    String key = userId + ":" + projectId;
    Entry entry = cache.get(key);
    if (entry == null || entry.expires < System.currentTimeMillis()) {
      if (cache.size() > 20000) {
        cache.clear();
      }
      entry = new Entry(AqDb.get().lookupAccess(userId, projectId));
      cache.put(key, entry);
    }
    return entry.access;
  }

  public static int level(String userId, long projectId) {
    AqDb.Access access = lookup(userId, projectId);
    return access == null ? AqDb.LEVEL_NONE : access.level;
  }

  /**
   * Returns the user id that storage should act as for this project (its
   * owner), or throws if the user lacks the needed level. Unknown projects are
   * passed through unchanged so the storage layer reports them as it always has.
   */
  public static String resolve(String userId, long projectId, int needed) {
    if (userId == null) {
      return null;
    }
    AqDb.Access access = lookup(userId, projectId);
    if (access == null) {
      return userId;
    }
    if (access.level < needed) {
      throw new SecurityException(new UnauthorizedAccessException(userId, projectId, null));
    }
    return access.ownerUuid;
  }
}
