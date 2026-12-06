package com.finsure.notification;

/**
 * Outbound email. The implementation ({@link OutboxNotificationSender}) queues the message in the
 * caller's transaction; it is delivered after commit through the configured transport
 * ({@code finsure.mail.transport}: SMTP, or the log in development).
 */
public interface NotificationSender {

    void sendEmail(String to, String subject, String body);
}
