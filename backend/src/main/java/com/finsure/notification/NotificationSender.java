package com.finsure.notification;

/**
 * Outbound message delivery (email/SMS). The default implementation only logs. Configure a
 * real transport (e.g. SMTP) in a deployment by providing another bean.
 */
public interface NotificationSender {

    void sendEmail(String to, String subject, String body);
}
