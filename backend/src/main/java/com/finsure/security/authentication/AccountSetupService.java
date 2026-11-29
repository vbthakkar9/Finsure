package com.finsure.security.authentication;

import com.finsure.common.exception.BusinessException;
import com.finsure.common.security.Tokens;
import com.finsure.common.web.ClientInfo;
import com.finsure.config.FinsureProperties;
import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import com.finsure.notification.NotificationSender;
import com.finsure.notification.TemplateRenderer;
import com.finsure.user.entity.User;
import com.finsure.user.entity.UserProfile;
import com.finsure.user.entity.UserStatus;
import com.finsure.user.repository.UserProfileRepository;
import com.finsure.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * "Choose your password" links for accounts created by a platform administrator (tenant owners).
 * Tokens are 256-bit random values; only their SHA-256 hash is stored, they are single use and
 * expire per {@code security.account_setup_ttl_hours}. Completing the setup activates the account.
 */
@Service
@RequiredArgsConstructor
public class AccountSetupService {

    private final JdbcTemplate jdbc;
    private final UserRepository userRepository;
    private final UserProfileRepository profileRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final ConfigurationService configurationService;
    private final NotificationSender notificationSender;
    private final TemplateRenderer templateRenderer;
    private final LoginAuditService loginAuditService;
    private final FinsureProperties properties;

    /** Issues a new link (earlier unused links stop working) and emails it. Runs in the caller's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void issue(UUID userId, UUID tenantId, String tenantName, UUID actor) {
        User user = userRepository.findById(userId).orElseThrow(() -> BusinessException.notFound("User"));
        if (user.getStatus() != UserStatus.PENDING) {
            throw BusinessException.badRequest("ACCOUNT_ALREADY_SET_UP", "This account already has a password");
        }
        int hours = configurationService.getInt("security.account_setup_ttl_hours", ConfigChain.PLATFORM);
        String token = Tokens.newToken();
        jdbc.update("UPDATE account_setup_tokens SET used_at = now() WHERE user_id = ? AND used_at IS NULL", userId);
        jdbc.update("""
                        INSERT INTO account_setup_tokens (user_id, tenant_id, token_hash, expires_at, created_by)
                        VALUES (?, ?, ?, ?, ?)""",
                userId, tenantId, Tokens.sha256(token), Timestamp.from(Instant.now().plusSeconds(hours * 3600L)), actor);
        String name = profileRepository.findByUserId(userId).map(UserProfile::getFullName).orElse("");
        String link = properties.getFrontend().getBaseUrl() + "/set-password?token=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
        TemplateRenderer.Rendered message = templateRenderer.render("OWNER_WELCOME", "EMAIL", null,
                Map.of("name", name, "tenantName", tenantName, "setupLink", link, "expiryHours", String.valueOf(hours)));
        notificationSender.sendEmail(user.getEmail(), message.subject(), message.body());
    }

    @Transactional(readOnly = true)
    public SetupPreview preview(String token) {
        Row row = find(token, false);
        User user = userRepository.findById(row.userId()).orElseThrow(SetupLinks::invalid);
        String name = profileRepository.findByUserId(user.getId()).map(UserProfile::getFullName).orElse(null);
        return new SetupPreview(user.getEmail(), name, row.tenantName());
    }

    /** Sets the password and activates the account. The caller starts the session after commit. */
    @Transactional
    public User complete(String token, String fullName, String password) {
        Row row = find(token, true);
        passwordPolicy.validate(password);
        User user = userRepository.findById(row.userId()).orElseThrow(SetupLinks::invalid);
        if (user.getStatus() != UserStatus.PENDING) {
            throw SetupLinks.invalid();
        }
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setPasswordChangedAt(Instant.now());
        user.setStatus(UserStatus.ACTIVE);
        user = userRepository.saveAndFlush(user);
        if (StringUtils.hasText(fullName)) {
            UserProfile profile = profileRepository.findByUserId(user.getId()).orElseGet(UserProfile::new);
            profile.setUserId(user.getId());
            profile.setFullName(fullName.trim());
            profileRepository.save(profile);
        }
        jdbc.update("UPDATE account_setup_tokens SET used_at = now() WHERE user_id = ? AND used_at IS NULL", user.getId());
        ClientInfo client = ClientInfo.current();
        loginAuditService.record(user.getId(), user.getEmail(), LoginEventType.ACCOUNT_SETUP_COMPLETED, null, null,
                client.ipAddress(), client.userAgent());
        return user;
    }

    private Row find(String token, boolean lock) {
        if (!StringUtils.hasText(token)) {
            throw SetupLinks.invalid();
        }
        List<Row> rows = jdbc.query("""
                        SELECT t.user_id, tn.name AS tenant_name FROM account_setup_tokens t
                        LEFT JOIN tenants tn ON tn.id = t.tenant_id
                        WHERE t.token_hash = ? AND t.used_at IS NULL AND t.expires_at > now()""" + (lock ? " FOR UPDATE OF t" : ""),
                (rs, i) -> new Row(rs.getObject("user_id", UUID.class), rs.getString("tenant_name")), Tokens.sha256(token));
        return rows.stream().findFirst().orElseThrow(SetupLinks::invalid);
    }

    private record Row(UUID userId, String tenantName) {
    }

    public record SetupPreview(String email, String fullName, String tenantName) {
    }

    private static final class SetupLinks {
        static BusinessException invalid() {
            return BusinessException.badRequest("INVALID_SETUP_LINK",
                    "This link is invalid or has expired. Ask your Finsure administrator for a new one.");
        }
    }
}
