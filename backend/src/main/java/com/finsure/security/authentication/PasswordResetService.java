package com.finsure.security.authentication;

import com.finsure.common.exception.BusinessException;
import com.finsure.common.web.ClientInfo;
import com.finsure.config.FinsureProperties;
import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import com.finsure.notification.NotificationSender;
import com.finsure.notification.TemplateRenderer;
import com.finsure.security.session.SessionService;
import com.finsure.user.entity.User;
import com.finsure.user.entity.UserStatus;
import com.finsure.user.repository.UserProfileRepository;
import com.finsure.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Forgot/reset password. Tokens are 256-bit random values. Only their SHA-256 hash is
 * stored, they are single use, and they expire per security.password_reset_token_minutes.
 * A successful reset ends all sessions of the user.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final UserProfileRepository profileRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final ConfigurationService configurationService;
    private final NotificationSender notificationSender;
    private final TemplateRenderer templateRenderer;
    private final SessionService sessionService;
    private final LoginAuditService loginAuditService;
    private final FinsureProperties properties;
    private final JdbcTemplate jdbc;

    /** Always succeeds from the caller's perspective, so it does not reveal whether an account exists. */
    @Transactional
    public void requestReset(String email) {
        ClientInfo client = ClientInfo.current();
        Optional<User> user = userRepository.findByEmailIgnoreCase(email.trim())
                .filter(u -> u.getStatus() == UserStatus.ACTIVE);
        if (user.isEmpty()) {
            log.info("Password reset requested for unknown or inactive account");
            return;
        }
        int validMinutes = configurationService.getInt("security.password_reset_token_minutes", ConfigChain.PLATFORM);
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);

        jdbc.update("UPDATE password_reset_tokens SET used_at = now() WHERE user_id = ? AND used_at IS NULL", user.get().getId());
        jdbc.update("""
                        INSERT INTO password_reset_tokens (user_id, token_hash, expires_at, requested_ip)
                        VALUES (?, ?, ?, ?)""",
                user.get().getId(), sha256(token), Timestamp.from(Instant.now().plusSeconds(validMinutes * 60L)),
                client.ipAddress());

        String name = profileRepository.findByUserId(user.get().getId()).map(p -> p.getFullName()).orElse("");
        String link = properties.getFrontend().getBaseUrl() + "/reset-password?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8);
        TemplateRenderer.Rendered message = templateRenderer.render("PASSWORD_RESET", "EMAIL", null,
                Map.of("name", name, "resetLink", link, "expiryMinutes", String.valueOf(validMinutes)));
        notificationSender.sendEmail(user.get().getEmail(), message.subject(), message.body());
        loginAuditService.record(user.get().getId(), user.get().getEmail(), LoginEventType.PASSWORD_RESET_REQUESTED,
                null, null, client.ipAddress(), client.userAgent());
    }

    @Transactional
    public void resetPassword(String token, String newPassword) {
        List<UUID> userIds = jdbc.queryForList("""
                        SELECT user_id FROM password_reset_tokens
                        WHERE token_hash = ? AND used_at IS NULL AND expires_at > now()
                        FOR UPDATE""", UUID.class, sha256(token));
        if (userIds.isEmpty()) {
            throw BusinessException.badRequest("INVALID_RESET_TOKEN", "This reset link is invalid or has expired");
        }
        passwordPolicy.validate(newPassword);
        User user = userRepository.findById(userIds.get(0)).orElseThrow(() -> BusinessException.notFound("User"));
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setPasswordChangedAt(Instant.now());
        userRepository.save(user);
        jdbc.update("UPDATE password_reset_tokens SET used_at = now() WHERE user_id = ? AND used_at IS NULL", user.getId());

        int revoked = sessionService.revokeAll(user.getId(), null);
        ClientInfo client = ClientInfo.current();
        loginAuditService.record(user.getId(), user.getEmail(), LoginEventType.PASSWORD_RESET_COMPLETED,
                revoked > 0 ? "SESSIONS_REVOKED:" + revoked : null, null, client.ipAddress(), client.userAgent());
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
