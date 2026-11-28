package com.finsure.notification;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Default sender: writes outgoing emails to the application log instead of sending them.
 * A warning is logged so this is never mistaken for real delivery. A real transport is added
 * by declaring another {@link NotificationSender} bean annotated with {@code @Primary}.
 */
@Slf4j
@Component
public class LoggingNotificationSender implements NotificationSender {

    @Override
    public void sendEmail(String to, String subject, String body) {
        log.warn("EMAIL NOT SENT (no mail transport configured). to={} subject=\"{}\"\n{}", to, subject, body);
    }
}
