package com.finsure.security.session;

import com.finsure.security.authentication.LoginAuditService;
import com.finsure.security.authentication.LoginEventType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Session lifecycle on top of Spring Session JDBC: creation, listing, concurrent-session
 * limits and revocation. Sessions are indexed by user id (principal name index).
 */
@Service
@RequiredArgsConstructor
public class SessionService {

    private final FindByIndexNameSessionRepository<? extends Session> sessionRepository;
    private final LoginAuditService loginAuditService;

    /**
     * Binds the authenticated identity to the server-side session of this request.
     * The session id is intentionally not rotated: session fixation protection is out of scope
     * for the initial release (see docs/security.md).
     */
    public HttpSession establish(HttpServletRequest request, UUID userId, int timeoutSeconds,
                                 String clientIp, String userAgent) {
        HttpSession session = request.getSession(true);
        session.setAttribute(SessionAttributes.USER_ID, userId.toString());
        session.setAttribute(FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME, userId.toString());
        session.setAttribute(SessionAttributes.LOGIN_AT, Instant.now().toEpochMilli());
        session.setAttribute(SessionAttributes.CLIENT_IP, clientIp);
        session.setAttribute(SessionAttributes.USER_AGENT, userAgent);
        session.setMaxInactiveInterval(timeoutSeconds);
        return session;
    }

    /**
     * Ends the oldest persisted sessions so that, including the one being created, the user
     * has at most {@code maxSessions} active sessions.
     */
    public void enforceConcurrentLimit(UUID userId, int maxSessions, String currentSessionId) {
        List<? extends Session> others = activeSessions(userId).values().stream()
                .filter(s -> !s.getId().equals(currentSessionId))
                .sorted(Comparator.comparing(Session::getCreationTime))
                .toList();
        int excess = others.size() - (maxSessions - 1);
        for (int i = 0; i < excess; i++) {
            Session victim = others.get(i);
            sessionRepository.deleteById(victim.getId());
            loginAuditService.record(userId, null, LoginEventType.SESSION_EVICTED, "MAX_CONCURRENT_SESSIONS",
                    handleOf(victim.getId()), null, null);
        }
    }

    public List<SessionInfo> listForUser(UUID userId, String currentSessionId) {
        return activeSessions(userId).values().stream()
                .sorted(Comparator.comparing(Session::getLastAccessedTime).reversed())
                .map(s -> toInfo(s, currentSessionId))
                .toList();
    }

    /** Revokes one session of a user identified by its public handle. */
    public boolean revoke(UUID userId, String handle) {
        for (Session s : activeSessions(userId).values()) {
            if (handleOf(s.getId()).equals(handle)) {
                sessionRepository.deleteById(s.getId());
                return true;
            }
        }
        return false;
    }

    /** Revokes all sessions of a user, optionally keeping one (e.g. the caller's own). */
    public int revokeAll(UUID userId, String exceptSessionId) {
        int count = 0;
        for (Session s : activeSessions(userId).values()) {
            if (!s.getId().equals(exceptSessionId)) {
                sessionRepository.deleteById(s.getId());
                count++;
            }
        }
        return count;
    }

    private Map<String, ? extends Session> activeSessions(UUID userId) {
        Map<String, ? extends Session> sessions = sessionRepository.findByPrincipalName(userId.toString());
        sessions.values().removeIf(Session::isExpired);
        return sessions;
    }

    private SessionInfo toInfo(Session s, String currentSessionId) {
        Instant expiresAt = s.getLastAccessedTime().plus(s.getMaxInactiveInterval());
        return new SessionInfo(handleOf(s.getId()), s.getCreationTime(), s.getLastAccessedTime(), expiresAt,
                s.getAttribute(SessionAttributes.CLIENT_IP), s.getAttribute(SessionAttributes.USER_AGENT),
                Objects.equals(s.getId(), currentSessionId));
    }

    public static String handleOf(String sessionId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sessionId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
