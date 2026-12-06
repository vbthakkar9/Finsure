package com.finsure.notification.mail;

import java.util.UUID;

/** One email to deliver. {@code id} is the outbox row (null for a test email). */
public record OutgoingEmail(UUID id, String to, String subject, String body) {
}
