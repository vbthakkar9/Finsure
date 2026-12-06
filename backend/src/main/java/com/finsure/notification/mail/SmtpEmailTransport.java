package com.finsure.notification.mail;

import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;

/** Sends plain-text UTF-8 emails through the SMTP server in {@code spring.mail.*}. Logs no content. */
@Slf4j
public class SmtpEmailTransport implements EmailTransport {

    private final JavaMailSender sender;
    private final FinsureMailProperties properties;
    private final String host;

    public SmtpEmailTransport(JavaMailSender sender, FinsureMailProperties properties, String host) {
        this.sender = sender;
        this.properties = properties;
        this.host = host;
    }

    @Override
    public void send(OutgoingEmail email) throws Exception {
        MimeMessage message = sender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
        helper.setFrom(properties.getFrom(), properties.getFromName());
        if (StringUtils.hasText(properties.getReplyTo())) {
            helper.setReplyTo(properties.getReplyTo());
        }
        helper.setTo(email.to());
        helper.setSubject(email.subject());
        helper.setText(email.body(), false);
        sender.send(message);
        log.info("Email {} sent to {}", email.id(), email.to());
    }

    @Override
    public String name() {
        return "smtp";
    }

    @Override
    public String host() {
        return host;
    }
}
