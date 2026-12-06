package com.finsure.notification;

import com.finsure.notification.mail.EmailDispatcher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Queues emails in {@code email_outbox} inside the caller's transaction: a rolled-back operation
 * sends nothing. Delivery happens after commit in {@link EmailDispatcher}, so a slow or failing
 * mail server never holds or breaks a business transaction.
 */
@Component
public class OutboxNotificationSender implements NotificationSender {

    private final JdbcTemplate jdbc;
    private final EmailDispatcher dispatcher;

    public OutboxNotificationSender(JdbcTemplate jdbc, EmailDispatcher dispatcher) {
        this.jdbc = jdbc;
        this.dispatcher = dispatcher;
    }

    @Override
    public void sendEmail(String to, String subject, String body) {
        jdbc.update("INSERT INTO email_outbox (recipient, subject, body) VALUES (?, ?, ?)",
                to, subject.length() > 500 ? subject.substring(0, 500) : subject, body);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatcher.wakeUp();
                }
            });
        } else {
            dispatcher.wakeUp();
        }
    }
}
