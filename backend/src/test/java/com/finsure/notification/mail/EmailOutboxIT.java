package com.finsure.notification.mail;

import com.finsure.notification.OutboxNotificationSender;
import com.finsure.support.AbstractIntegrationTest;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Email outbox: queued in the caller's transaction, delivered by SMTP (GreenMail) after commit,
 * retried with backoff, FAILED after the last attempt, resendable, recovered after a crash, cleaned up.
 * The application context mocks {@code NotificationSender}, so the outbox sender and dispatcher are
 * built here around the real database.
 */
@ExtendWith(OutputCaptureExtension.class)
class EmailOutboxIT extends AbstractIntegrationTest {

    @Autowired
    private TransactionTemplate tx;

    private GreenMail greenMail;
    private FinsureMailProperties properties;
    private EmailDispatcher smtpDispatcher;
    private OutboxNotificationSender sender;

    @BeforeEach
    void startSmtp() {
        greenMail = new GreenMail(ServerSetupTest.SMTP.dynamicPort());
        greenMail.start();
        JavaMailSenderImpl mail = new JavaMailSenderImpl();
        mail.setHost("localhost");
        mail.setPort(greenMail.getSmtp().getPort());
        properties = new FinsureMailProperties();
        properties.setTransport(FinsureMailProperties.Transport.SMTP);
        properties.setFrom("no-reply@finsure.test");
        properties.setFromName("Finsure Test");
        smtpDispatcher = new EmailDispatcher(jdbc, new SmtpEmailTransport(mail, properties, "localhost"), properties, false);
        sender = new OutboxNotificationSender(jdbc, smtpDispatcher);
        jdbc.update("DELETE FROM email_outbox");
    }

    @AfterEach
    void stopSmtp() {
        greenMail.stop();
    }

    @Test
    void queuedEmailIsDeliveredBySmtpWithoutLoggingItsLink(CapturedOutput output) throws Exception {
        String token = "tok" + UUID.randomUUID().toString().replace("-", "");
        tx.executeWithoutResult(s -> sender.sendEmail("owner@pharma.test", "Reset your Finsure password",
                "Open http://localhost:5173/reset-password?token=" + token + " to continue."));
        UUID id = onlyRow();
        assertThat(rowStatus(id)).isEqualTo("PENDING");

        assertThat(smtpDispatcher.dispatchDue(Instant.now())).isEqualTo(1);
        assertThat(greenMail.waitForIncomingEmail(5000, 1)).isTrue();
        MimeMessage received = greenMail.getReceivedMessages()[0];
        assertThat(received.getSubject()).isEqualTo("Reset your Finsure password");
        assertThat(((InternetAddress) received.getFrom()[0]).getAddress()).isEqualTo("no-reply@finsure.test");
        assertThat(((InternetAddress) received.getFrom()[0]).getPersonal()).isEqualTo("Finsure Test");
        assertThat(received.getAllRecipients()[0].toString()).isEqualTo("owner@pharma.test");
        assertThat(GreenMailUtil.getBody(received)).contains("reset-password?token=" + token);

        Map<String, Object> row = jdbc.queryForMap("SELECT status, attempts, sent_at FROM email_outbox WHERE id = ?", id);
        assertThat(row.get("status")).isEqualTo("SENT");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(row.get("sent_at")).isNotNull();
        // SMTP logs only the recipient, never the body.
        assertThat(output.getAll()).contains("sent to owner@pharma.test").doesNotContain(token);
        // Nothing left to send.
        assertThat(smtpDispatcher.dispatchDue(Instant.now())).isZero();
    }

    @Test
    void rolledBackTransactionQueuesNothing() {
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            sender.sendEmail("invitee@pharma.test", "You are invited", "link");
            throw new IllegalStateException("validation failed after the email call");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox", Long.class)).isZero();
    }

    @Test
    void failuresAreRetriedWithBackoffThenFailedAndCanBeResent() throws Exception {
        properties.setMaxAttempts(3);
        EmailTransport down = new EmailTransport() {
            @Override
            public void send(OutgoingEmail email) throws Exception {
                throw new jakarta.mail.MessagingException("Could not connect to SMTP host",
                        new java.net.ConnectException("Connection refused"));
            }

            @Override
            public String name() {
                return "smtp";
            }
        };
        EmailDispatcher failing = new EmailDispatcher(jdbc, down, properties, false);
        tx.executeWithoutResult(s -> sender.sendEmail("someone@pharma.test", "Hello", "Body"));
        UUID id = onlyRow();
        Instant t0 = Instant.now();

        assertThat(failing.dispatchDue(t0)).isZero();
        Map<String, Object> row = jdbc.queryForMap("SELECT status, attempts, last_error, next_attempt_at FROM email_outbox WHERE id = ?", id);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat((String) row.get("last_error")).contains("Could not connect").contains("Connection refused");
        assertThat(((Timestamp) row.get("next_attempt_at")).toInstant()).isCloseTo(t0.plus(Duration.ofMinutes(1)), within());

        // Not due yet: nothing is attempted.
        assertThat(failing.dispatchDue(t0.plusSeconds(30))).isZero();
        assertThat(jdbc.queryForObject("SELECT attempts FROM email_outbox WHERE id = ?", Integer.class, id)).isEqualTo(1);

        Instant t1 = t0.plus(Duration.ofMinutes(2));
        failing.dispatchDue(t1);
        assertThat(((Timestamp) jdbc.queryForObject("SELECT next_attempt_at FROM email_outbox WHERE id = ?", Timestamp.class, id))
                .toInstant()).isCloseTo(t1.plus(Duration.ofMinutes(5)), within());
        failing.dispatchDue(t1.plus(Duration.ofMinutes(10)));
        assertThat(rowStatus(id)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT attempts FROM email_outbox WHERE id = ?", Integer.class, id)).isEqualTo(3);

        // A platform administrator sends it again; it is then delivered.
        mvc.perform(post("/api/v1/platform/emails/" + id + "/resend").cookie(platformAdmin())).andExpect(status().isOk());
        assertThat(rowStatus(id)).isEqualTo("PENDING");
        assertThat(smtpDispatcher.dispatchDue(Instant.now())).isEqualTo(1);
        assertThat(greenMail.waitForIncomingEmail(5000, 1)).isTrue();
        assertThat(rowStatus(id)).isEqualTo("SENT");
    }

    @Test
    void stuckRowsAreRecoveredAndOldEmailsCleanedUp() {
        tx.executeWithoutResult(s -> sender.sendEmail("a@pharma.test", "Stuck", "Body"));
        UUID stuck = onlyRow();
        jdbc.update("UPDATE email_outbox SET status = 'SENDING', updated_at = now() - interval '20 minutes' WHERE id = ?", stuck);
        assertThat(smtpDispatcher.recoverStuck(Instant.now())).isEqualTo(1);
        assertThat(rowStatus(stuck)).isEqualTo("PENDING");
        // A row claimed a moment ago is left alone.
        jdbc.update("UPDATE email_outbox SET status = 'SENDING', updated_at = now() WHERE id = ?", stuck);
        assertThat(smtpDispatcher.recoverStuck(Instant.now())).isZero();

        jdbc.update("UPDATE email_outbox SET status = 'SENT', created_at = now() - interval '31 days' WHERE id = ?", stuck);
        tx.executeWithoutResult(s -> sender.sendEmail("b@pharma.test", "Recent", "Body"));
        jdbc.update("UPDATE email_outbox SET status = 'FAILED', created_at = now() - interval '29 days' WHERE recipient = 'b@pharma.test'");
        assertThat(smtpDispatcher.cleanup(Instant.now())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox", Long.class)).isEqualTo(1);
    }

    @Test
    void smtpWithoutHostOrSenderRefusesToStart() {
        assertThatThrownBy(() -> EmailTransportConfig.validateSmtp("", null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FINSURE_SMTP_HOST").hasMessageContaining("FINSURE_MAIL_FROM");
        assertThatThrownBy(() -> EmailTransportConfig.validateSmtp("smtp.example.com", " "))
                .hasMessageContaining("FINSURE_MAIL_FROM").hasMessageNotContaining("FINSURE_SMTP_HOST");
        EmailTransportConfig.validateSmtp("smtp.example.com", "no-reply@example.com");
    }

    private UUID onlyRow() {
        return jdbc.queryForObject("SELECT id FROM email_outbox", UUID.class);
    }

    private String rowStatus(UUID id) {
        return jdbc.queryForObject("SELECT status FROM email_outbox WHERE id = ?", String.class, id);
    }

    private static org.assertj.core.data.TemporalUnitOffset within() {
        return new org.assertj.core.data.TemporalUnitWithinOffset(2, ChronoUnit.SECONDS);
    }
}
