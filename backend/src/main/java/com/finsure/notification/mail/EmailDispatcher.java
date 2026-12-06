package com.finsure.notification.mail;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Delivers queued emails from {@code email_outbox}. Rows are claimed with
 * {@code FOR UPDATE SKIP LOCKED} (safe with several instances) and sent outside any transaction.
 * Failures are retried with backoff; after {@code finsure.mail.max-attempts} the row is FAILED and a
 * platform administrator can resend it. Runs every 10 seconds and right after an email is queued.
 */
@Slf4j
@Component
public class EmailDispatcher {

    static final int BATCH = 20;
    /** Wait before attempt n+1 after n failed attempts. */
    static final List<Duration> BACKOFF = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30),
            Duration.ofHours(2), Duration.ofHours(6));
    static final Duration STUCK_AFTER = Duration.ofMinutes(10);

    private final JdbcTemplate jdbc;
    private final EmailTransport transport;
    private final FinsureMailProperties properties;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "email-dispatch");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean queued = new AtomicBoolean();
    /** False in automated tests, which call {@link #dispatchDue} themselves. */
    private final boolean enabled;

    public EmailDispatcher(JdbcTemplate jdbc, EmailTransport transport, FinsureMailProperties properties,
                           @Value("${finsure.mail.dispatch-enabled:true}") boolean enabled) {
        this.jdbc = jdbc;
        this.transport = transport;
        this.properties = properties;
        this.enabled = enabled;
    }

    /** Asks for a dispatch soon (coalesced: at most one waiting run). */
    public void wakeUp() {
        if (enabled && queued.compareAndSet(false, true)) {
            worker.submit(() -> {
                queued.set(false);
                safely();
            });
        }
    }

    @Scheduled(fixedDelayString = "${finsure.mail.poll-ms:10000}", initialDelayString = "${finsure.mail.poll-ms:10000}")
    public void poll() {
        if (enabled) {
            safely();
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        if (enabled) {
            recoverStuck(Instant.now());
            wakeUp();
        }
    }

    private void safely() {
        try {
            recoverStuck(Instant.now());
            dispatchDue(Instant.now());
        } catch (RuntimeException e) {
            log.error("Email dispatch failed", e);
        }
    }

    /** Sends every due email; returns how many were delivered. */
    public int dispatchDue(Instant now) {
        int sent = 0;
        for (int round = 0; round < 50; round++) {
            List<Claimed> batch = claim(now);
            for (Claimed c : batch) {
                if (deliver(c, now)) {
                    sent++;
                }
            }
            if (batch.size() < BATCH) {
                break;
            }
        }
        return sent;
    }

    /** Rows left SENDING by a crash go back to the queue. */
    public int recoverStuck(Instant now) {
        return jdbc.update("""
                UPDATE email_outbox SET status = 'PENDING', next_attempt_at = ?, updated_at = now()
                WHERE status = 'SENDING' AND updated_at < ?""",
                Timestamp.from(now), Timestamp.from(now.minus(STUCK_AFTER)));
    }

    /** Deletes finished emails older than the retention period (daily). */
    @Scheduled(cron = "0 45 3 * * *", zone = "Asia/Kolkata")
    public void cleanup() {
        int n = cleanup(Instant.now());
        if (n > 0) {
            log.info("Deleted {} old email(s) from the outbox", n);
        }
    }

    public int cleanup(Instant now) {
        return jdbc.update("DELETE FROM email_outbox WHERE status IN ('SENT', 'FAILED', 'CANCELLED') AND created_at < ?",
                Timestamp.from(now.minus(properties.getRetentionDays(), ChronoUnit.DAYS)));
    }

    private record Claimed(OutgoingEmail email, int attempts) {
    }

    private List<Claimed> claim(Instant now) {
        return jdbc.query("""
                        UPDATE email_outbox SET status = 'SENDING', attempts = attempts + 1, updated_at = now()
                        WHERE id IN (SELECT id FROM email_outbox
                                     WHERE status = 'PENDING' AND next_attempt_at <= GREATEST(CAST(? AS timestamptz), now())
                                     ORDER BY next_attempt_at LIMIT ? FOR UPDATE SKIP LOCKED)
                        RETURNING id, recipient, subject, body, attempts""",
                (rs, i) -> new Claimed(new OutgoingEmail(rs.getObject("id", UUID.class), rs.getString("recipient"),
                        rs.getString("subject"), rs.getString("body")), rs.getInt("attempts")),
                Timestamp.from(now), BATCH);
    }

    private boolean deliver(Claimed c, Instant now) {
        try {
            transport.send(c.email());
            jdbc.update("UPDATE email_outbox SET status = 'SENT', sent_at = now(), last_error = NULL, updated_at = now() WHERE id = ?",
                    c.email().id());
            return true;
        } catch (Exception e) {
            String error = errorText(e);
            boolean last = c.attempts() >= properties.getMaxAttempts();
            Duration wait = BACKOFF.get(Math.min(c.attempts(), BACKOFF.size()) - 1);
            jdbc.update("""
                            UPDATE email_outbox SET status = ?, last_error = ?, next_attempt_at = ?, updated_at = now()
                            WHERE id = ?""",
                    last ? "FAILED" : "PENDING", error, Timestamp.from(now.plus(wait)), c.email().id());
            log.warn("Email {} to {} failed (attempt {}{}): {}", c.email().id(), c.email().to(), c.attempts(),
                    last ? ", giving up" : "", error);
            return false;
        }
    }

    public static String errorText(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String text = e == root ? String.valueOf(e.getMessage())
                : e.getMessage() + " (" + root.getClass().getSimpleName() + ": " + root.getMessage() + ")";
        return text.length() > 1000 ? text.substring(0, 1000) : text;
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }
}
