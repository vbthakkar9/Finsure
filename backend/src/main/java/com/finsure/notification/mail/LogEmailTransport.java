package com.finsure.notification.mail;

import lombok.extern.slf4j.Slf4j;

/**
 * Development transport: writes the whole email, including its links, to the application log
 * instead of sending it. Never use it in production: the links are secrets.
 */
@Slf4j
public class LogEmailTransport implements EmailTransport {

    public LogEmailTransport() {
        log.warn("Emails are NOT delivered: finsure.mail.transport=log writes them to the log. "
                + "Set FINSURE_MAIL_TRANSPORT=smtp with the FINSURE_SMTP_* settings in production.");
    }

    @Override
    public void send(OutgoingEmail email) {
        log.warn("EMAIL NOT SENT (log transport). to={} subject=\"{}\"\n{}", email.to(), email.subject(), email.body());
    }

    @Override
    public String name() {
        return "log";
    }
}
