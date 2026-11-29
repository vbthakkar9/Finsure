package com.finsure.platform;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.platform.dto.PlatformDtos.MembershipDto;
import com.finsure.platform.dto.PlatformDtos.UserDetail;
import com.finsure.platform.dto.PlatformDtos.UserRow;
import com.finsure.security.authentication.PasswordResetService;
import com.finsure.security.session.SessionService;
import com.finsure.user.entity.User;
import com.finsure.user.entity.UserStatus;
import com.finsure.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Platform-wide user support: lookup across tenants, lock/unlock, password reset links, and
 * granting or revoking platform administration. Every change is audited (SECURITY).
 */
@Service
@RequiredArgsConstructor
public class PlatformUserService {

    private final NamedParameterJdbcTemplate jdbc;
    private final PlatformGuard guard;
    private final UserRepository userRepository;
    private final SessionService sessionService;
    private final PasswordResetService passwordResetService;
    private final AuditService auditService;

    @Transactional(readOnly = true)
    public PageResponse<UserRow> search(String q, String status, Boolean platformAdmin, int page, int size) {
        guard.require();
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 0);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("q", StringUtils.hasText(q) ? "%" + q.trim().toLowerCase(Locale.ROOT) + "%" : null, Types.VARCHAR)
                .addValue("status", StringUtils.hasText(status) ? status.toUpperCase(Locale.ROOT) : null, Types.VARCHAR)
                .addValue("admin", platformAdmin, Types.BOOLEAN)
                .addValue("limit", safeSize).addValue("offset", safePage * safeSize);
        String where = """
                FROM users u LEFT JOIN user_profiles p ON p.user_id = u.id
                WHERE (CAST(:q AS varchar) IS NULL OR lower(u.email) LIKE :q OR lower(p.full_name) LIKE :q)
                  AND (CAST(:status AS varchar) IS NULL OR u.status = :status)
                  AND (CAST(:admin AS boolean) IS NULL OR u.is_platform_admin = :admin)""";
        Long total = jdbc.queryForObject("SELECT count(*) " + where, params, Long.class);
        List<UserRow> items = jdbc.query("""
                        SELECT u.id, u.email, p.full_name, u.status, u.is_platform_admin, u.last_login_at, u.created_at,
                               (SELECT count(*) FROM organization_members om WHERE om.user_id = u.id
                                 AND om.status IN ('ACTIVE', 'SUSPENDED')) AS memberships
                        """ + where + " ORDER BY u.created_at DESC LIMIT :limit OFFSET :offset", params,
                (rs, i) -> new UserRow(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("full_name"),
                        rs.getString("status"), rs.getBoolean("is_platform_admin"), instant(rs.getTimestamp("last_login_at")),
                        rs.getTimestamp("created_at").toInstant(), rs.getLong("memberships")));
        long totalItems = total == null ? 0 : total;
        return new PageResponse<>(items, safePage, safeSize, totalItems, (int) ((totalItems + safeSize - 1) / safeSize));
    }

    @Transactional(readOnly = true)
    public UserDetail get(UUID userId) {
        guard.require();
        User user = load(userId);
        Map<String, Object> profile = jdbc.queryForList("SELECT full_name, mobile FROM user_profiles WHERE user_id = :id",
                new MapSqlParameterSource("id", userId)).stream().findFirst().orElse(Map.of());
        List<MembershipDto> memberships = jdbc.query("""
                        SELECT t.id AS tenant_id, t.name AS tenant_name, o.id AS org_id, o.name AS org_name, om.status,
                               om.is_owner
                        FROM organization_members om JOIN organizations o ON o.id = om.organization_id
                        JOIN tenants t ON t.id = o.tenant_id
                        WHERE om.user_id = :id ORDER BY t.name, o.name""",
                new MapSqlParameterSource("id", userId),
                (rs, i) -> new MembershipDto(rs.getObject("tenant_id", UUID.class), rs.getString("tenant_name"),
                        rs.getObject("org_id", UUID.class), rs.getString("org_name"), rs.getString("status"),
                        rs.getBoolean("is_owner")));
        return new UserDetail(user.getId(), user.getEmail(), (String) profile.get("full_name"), (String) profile.get("mobile"),
                user.getStatus().name(), user.isPlatformAdmin(), user.getLastLoginAt(), user.getCreatedAt(), memberships,
                sessionService.listForUser(userId, null));
    }

    /** Locks or unlocks an account. Locking ends all sessions; a locked user cannot sign in. */
    @Transactional
    public UserDetail setLocked(UUID userId, boolean locked, String reason) {
        UUID actor = guard.require();
        if (userId.equals(actor)) {
            throw BusinessException.badRequest("SELF_MANAGEMENT", "You cannot lock your own account");
        }
        User user = load(userId);
        UserStatus target = locked ? UserStatus.LOCKED : UserStatus.ACTIVE;
        if (locked && user.getStatus() != UserStatus.ACTIVE) {
            throw BusinessException.badRequest("INVALID_STATUS", "Only active accounts can be locked");
        }
        if (!locked && user.getStatus() != UserStatus.LOCKED) {
            throw BusinessException.badRequest("INVALID_STATUS", "The account is not locked");
        }
        if (locked && user.isPlatformAdmin() && activeAdminCount() <= 1) {
            throw BusinessException.badRequest("LAST_PLATFORM_ADMIN", "The last platform administrator cannot be locked");
        }
        user.setStatus(target);
        userRepository.saveAndFlush(user);
        int revoked = locked ? sessionService.revokeAll(userId, null) : 0;
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", StringUtils.hasText(reason) ? reason.trim() : null);
        details.put("sessionsRevoked", revoked);
        audit(actor, locked ? "USER_LOCKED" : "USER_UNLOCKED", userId, details);
        return get(userId);
    }

    /** Emails a password reset link to an active account (the same flow as "forgot password"). */
    @Transactional
    public void sendPasswordReset(UUID userId) {
        UUID actor = guard.require();
        User user = load(userId);
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw BusinessException.badRequest("INVALID_STATUS", "Reset links can only be sent to active accounts");
        }
        passwordResetService.requestReset(user.getEmail());
        audit(actor, "PASSWORD_RESET_SENT", userId, Map.of());
    }

    @Transactional
    public UserDetail setPlatformAdmin(UUID userId, boolean admin) {
        UUID actor = guard.require();
        User user = load(userId);
        if (!admin && userId.equals(actor)) {
            throw BusinessException.badRequest("SELF_MANAGEMENT", "You cannot remove your own platform administration");
        }
        if (admin && user.getStatus() != UserStatus.ACTIVE) {
            throw BusinessException.badRequest("INVALID_STATUS", "Only active accounts can become platform administrators");
        }
        if (!admin && user.isPlatformAdmin() && activeAdminCount() <= 1) {
            throw BusinessException.badRequest("LAST_PLATFORM_ADMIN", "The last platform administrator cannot be removed");
        }
        if (user.isPlatformAdmin() != admin) {
            user.setPlatformAdmin(admin);
            userRepository.saveAndFlush(user);
            audit(actor, admin ? "PLATFORM_ADMIN_GRANTED" : "PLATFORM_ADMIN_REVOKED", userId, Map.of());
        }
        return get(userId);
    }

    private long activeAdminCount() {
        Long n = jdbc.queryForObject("SELECT count(*) FROM users WHERE is_platform_admin AND status = 'ACTIVE'",
                new MapSqlParameterSource(), Long.class);
        return n == null ? 0 : n;
    }

    private User load(UUID userId) {
        return userRepository.findById(userId).orElseThrow(() -> BusinessException.notFound("User"));
    }

    private void audit(UUID actor, String action, UUID userId, Map<String, Object> details) {
        auditService.record(AuditEvent.builder().actorUserId(actor).category(AuditCategory.SECURITY).action(action)
                .entityType("user").entityId(userId).details(details).build());
    }

    private static java.time.Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
