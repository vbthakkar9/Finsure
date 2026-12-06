package com.finsure.notification.mail;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Outbound email settings ({@code finsure.mail.*}); the SMTP server itself is {@code spring.mail.*}. */
@Getter
@Setter
@ConfigurationProperties(prefix = "finsure.mail")
public class FinsureMailProperties {

    public enum Transport { SMTP, LOG }

    /** SMTP delivers; LOG writes emails (with their secret links) to the log and is for development only. */
    private Transport transport = Transport.LOG;
    /** Sender address, required for SMTP. Its domain should publish SPF and DKIM records. */
    private String from;
    private String fromName = "Finsure";
    private String replyTo;
    /** Attempts before an email is marked FAILED. */
    private int maxAttempts = 6;
    /** Sent, failed and cancelled emails are deleted after this many days (their bodies hold secret links). */
    private int retentionDays = 30;
}
