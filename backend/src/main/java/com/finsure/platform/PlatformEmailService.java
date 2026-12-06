package com.finsure.platform;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditOutcome;
import com.finsure.audit.AuditService;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.notification.mail.EmailDispatcher;
import com.finsure.notification.mail.EmailTransport;
import com.finsure.notification.mail.FinsureMailProperties;
import com.finsure.notification.mail.OutgoingEmail;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Platform console view of the email outbox: delivery status, resend, cancel and a test email.
 * Bodies are never returned (they hold password-setup, reset and invitation links).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlatformEmailService {

    private static final Set<String> STATUSES = Set.of("PENDING", "SENDING", "SENT", "FAILED", "CANCELLED");

    private final NamedParameterJdbcTemplate jdbc;
    private final PlatformGuard guard;
    private final EmailTransport transport;
    private final EmailDispatcher dispatcher;
    private final FinsureMailProperties properties;
    private final AuditService auditService;

    public record EmailRow(UUID id, String recipient, String subject, String status, int attempts, String lastError,
                           Instant nextAttemptAt, Instant createdAt, Instant sentAt) {
    }

    public record EmailStatus(String transport, String host, String from, int maxAttempts, int retentionDays,
                              Map<String, Long> counts) {
    }

    public record TestResult(boolean sent, String error) {
    }

    @Transactional(readOnly = true)
    public EmailStatus status() {
        guard.require();
        Map<String, Long> counts = new LinkedHashMap<>();
        STATUSES.stream().sorted().forEach(s -> counts.put(s, 0L));
        jdbc.query("SELECT status, count(*) AS n FROM email_outbox GROUP BY status", rs -> {
            counts.put(rs.getString("status"), rs.getLong("n"));
        });
        String from = StringUtils.hasText(properties.getFrom())
                ? properties.getFromName() + " <" + properties.getFrom() + ">" : null;
        return new EmailStatus(transport.name(), transport.host(), from, properties.getMaxAttempts(),
                properties.getRetentionDays(), counts);
    }

    @Transactional(readOnly = true)
    public PageResponse<EmailRow> list(String status, String q, int page, int size) {
        guard.require();
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        List<String> where = new ArrayList<>();
        MapSqlParameterSource params = new MapSqlParameterSource();
        if (StringUtils.hasText(status)) {
            if (!STATUSES.contains(status)) {
                throw BusinessException.badRequest("INVALID_PARAMETER", "status", "Unknown status");
            }
            where.add("status = :status");
            params.addValue("status", status);
        }
        if (StringUtils.hasText(q)) {
            where.add("(lower(recipient) LIKE :q OR lower(subject) LIKE :q)");
            params.addValue("q", "%" + q.trim().toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        String filter = where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where);
        Long total = jdbc.queryForObject("SELECT count(*) FROM email_outbox" + filter, params, Long.class);
        params.addValue("limit", safeSize).addValue("offset", safePage * safeSize);
        List<EmailRow> items = jdbc.query("""
                SELECT id, recipient, subject, status, attempts, last_error, next_attempt_at, created_at, sent_at
                FROM email_outbox""" + filter + " ORDER BY created_at DESC LIMIT :limit OFFSET :offset", params, this::row);
        long totalItems = total == null ? 0 : total;
        return new PageResponse<>(items, safePage, safeSize, totalItems, (int) ((totalItems + safeSize - 1) / safeSize));
    }

    /** Puts a failed or cancelled email back in the queue with fresh attempts. */
    @Transactional
    public EmailRow resend(UUID id) {
        UUID actor = guard.require();
        int n = jdbc.update("""
                UPDATE email_outbox SET status = 'PENDING', attempts = 0, next_attempt_at = now(), updated_at = now()
                WHERE id = :id AND status IN ('FAILED', 'CANCELLED')""", new MapSqlParameterSource("id", id));
        EmailRow row = get(id);
        if (n == 0) {
            throw BusinessException.conflict("INVALID_STATUS", "Only failed or cancelled emails can be sent again");
        }
        audit(actor, "EMAIL_RESENT", id, Map.of("recipient", row.recipient()));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                dispatcher.wakeUp();
            }
        });
        return row;
    }

    @Transactional
    public EmailRow cancel(UUID id) {
        UUID actor = guard.require();
        int n = jdbc.update("UPDATE email_outbox SET status = 'CANCELLED', updated_at = now() WHERE id = :id AND status = 'PENDING'",
                new MapSqlParameterSource("id", id));
        EmailRow row = get(id);
        if (n == 0) {
            throw BusinessException.conflict("INVALID_STATUS", "Only emails waiting to be sent can be cancelled");
        }
        audit(actor, "EMAIL_CANCELLED", id, Map.of("recipient", row.recipient()));
        return row;
    }

    /** Sends a test email now through the configured transport and reports the result. */
    public TestResult sendTest(String to) {
        UUID actor = guard.require();
        String error = null;
        try {
            transport.send(new OutgoingEmail(null, to, "Finsure test email",
                    "This is a test email from Finsure.\n\nIf you received it, outgoing email is configured correctly."));
        } catch (Exception e) {
            error = EmailDispatcher.errorText(e);
            log.warn("Test email to {} failed: {}", to, error);
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("recipient", to);
        details.put("transport", transport.name());
        if (error != null) {
            details.put("error", error);
        }
        auditService.recordIndependent(AuditEvent.builder().actorUserId(actor).category(AuditCategory.SYSTEM)
                .action("EMAIL_TEST_SENT").entityType("email").outcome(error == null ? AuditOutcome.SUCCESS : AuditOutcome.FAILURE)
                .details(details).build());
        return new TestResult(error == null, error);
    }

    private EmailRow get(UUID id) {
        return jdbc.query("""
                        SELECT id, recipient, subject, status, attempts, last_error, next_attempt_at, created_at, sent_at
                        FROM email_outbox WHERE id = :id""", new MapSqlParameterSource("id", id), this::row)
                .stream().findFirst().orElseThrow(() -> BusinessException.notFound("Email"));
    }

    private void audit(UUID actor, String action, UUID id, Map<String, Object> details) {
        auditService.record(AuditEvent.builder().actorUserId(actor).category(AuditCategory.SYSTEM).action(action)
                .entityType("email").entityId(id).outcome(AuditOutcome.SUCCESS).details(details).build());
    }

    private EmailRow row(ResultSet rs, int i) throws SQLException {
        return new EmailRow(rs.getObject("id", UUID.class), rs.getString("recipient"), rs.getString("subject"),
                rs.getString("status"), rs.getInt("attempts"), rs.getString("last_error"), instant(rs.getTimestamp("next_attempt_at")),
                instant(rs.getTimestamp("created_at")), instant(rs.getTimestamp("sent_at")));
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
