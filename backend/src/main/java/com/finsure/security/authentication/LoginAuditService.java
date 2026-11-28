package com.finsure.security.authentication;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Writes authentication events to login_audit_logs. Each event commits in its own
 * transaction so it survives a rollback of the calling operation.
 */
@Service
@RequiredArgsConstructor
public class LoginAuditService {

    private final JdbcTemplate jdbcTemplate;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(UUID userId, String email, LoginEventType type, String failureReason,
                       String sessionRef, String ip, String userAgent) {
        jdbcTemplate.update("""
                        INSERT INTO login_audit_logs (user_id, email, event_type, failure_reason, session_ref, ip_address, user_agent)
                        VALUES (?, ?, ?, ?, ?, ?, ?)""",
                userId, truncate(email, 254), type.name(), failureReason, sessionRef, truncate(ip, 45), truncate(userAgent, 500));
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
