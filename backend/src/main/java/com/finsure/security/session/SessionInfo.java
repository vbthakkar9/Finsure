package com.finsure.security.session;

import java.time.Instant;

/**
 * Public view of a session. {@code handle} is a SHA-256 digest of the session id, so the
 * raw session id (a bearer credential) is never exposed through the API.
 */
public record SessionInfo(String handle, Instant createdAt, Instant lastAccessedAt, Instant expiresAt,
                          String ipAddress, String userAgent, boolean current) {
}
