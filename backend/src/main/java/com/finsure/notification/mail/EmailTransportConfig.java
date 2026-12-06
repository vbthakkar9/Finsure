package com.finsure.notification.mail;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/** Chooses the email transport. SMTP without a host or sender address refuses to start. */
@Configuration
public class EmailTransportConfig {

    @Bean
    public EmailTransport emailTransport(FinsureMailProperties properties, ObjectProvider<JavaMailSender> sender,
                                         Environment environment) {
        if (properties.getTransport() != FinsureMailProperties.Transport.SMTP) {
            return new LogEmailTransport();
        }
        String host = environment.getProperty("spring.mail.host");
        validateSmtp(host, properties.getFrom());
        JavaMailSender mailSender = sender.getIfAvailable();
        if (mailSender == null) {
            throw new IllegalStateException("finsure.mail.transport=smtp but no mail sender is configured (spring.mail.host)");
        }
        return new SmtpEmailTransport(mailSender, properties, host);
    }

    static void validateSmtp(String host, String from) {
        List<String> missing = new ArrayList<>();
        if (!StringUtils.hasText(host)) {
            missing.add("FINSURE_SMTP_HOST (spring.mail.host)");
        }
        if (!StringUtils.hasText(from)) {
            missing.add("FINSURE_MAIL_FROM (finsure.mail.from)");
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("finsure.mail.transport=smtp requires " + String.join(" and ", missing)
                    + ". Set them, or FINSURE_MAIL_TRANSPORT=log for development.");
        }
    }
}
