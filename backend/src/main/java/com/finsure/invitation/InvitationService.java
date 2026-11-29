package com.finsure.invitation;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.authorization.RoleGrantPolicy;
import com.finsure.authorization.ScopeType;
import com.finsure.common.exception.BusinessException;
import com.finsure.common.security.Tokens;
import com.finsure.common.web.ClientInfo;
import com.finsure.config.FinsureProperties;
import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import com.finsure.invitation.dto.InvitationDtos.AcceptInvitationRequest;
import com.finsure.invitation.dto.InvitationDtos.CreateInvitationRequest;
import com.finsure.invitation.dto.InvitationDtos.InvitationDto;
import com.finsure.invitation.dto.InvitationDtos.InvitationPreview;
import com.finsure.notification.NotificationSender;
import com.finsure.notification.TemplateRenderer;
import com.finsure.role.Role;
import com.finsure.role.RoleAssignmentService;
import com.finsure.role.RoleAssignmentService.ScopeTarget;
import com.finsure.security.authentication.AuthService;
import com.finsure.security.authentication.PasswordPolicy;
import com.finsure.security.authentication.dto.AuthDtos.MeResponse;
import com.finsure.security.principal.SecurityUtils;
import com.finsure.subscription.SubscriptionService;
import com.finsure.user.entity.User;
import com.finsure.user.entity.UserProfile;
import com.finsure.user.entity.UserStatus;
import com.finsure.user.repository.UserProfileRepository;
import com.finsure.user.repository.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Invitations into an organization with one initial role at organization, company or store
 * scope. Tokens are 256-bit random values, stored only as SHA-256 hashes, single use and valid
 * for security.invitation_ttl_hours. Accepting creates the account (new email) or links the
 * existing account (after confirming its password), then starts a session.
 */
@Service
@RequiredArgsConstructor
public class InvitationService {

    private static final String SELECT_INVITATION = """
            SELECT i.id, i.tenant_id, i.organization_id, i.email, i.full_name, i.role_id, r.name AS role_name, r.code AS role_code,
                   r.is_system AS role_system, r.status AS role_status, i.scope_type, i.scope_id, i.status,
                   CASE i.scope_type WHEN 'ORGANIZATION' THEN o.name
                                     WHEN 'COMPANY' THEN (SELECT c.name FROM companies c WHERE c.id = i.scope_id)
                                     ELSE (SELECT s.name || ' (' || s.code || ')' FROM stores s WHERE s.id = i.scope_id) END AS scope_name,
                   CASE WHEN i.status = 'PENDING' AND i.expires_at <= now() THEN 'EXPIRED' ELSE i.status END AS effective_status,
                   i.expires_at, i.created_at, i.accepted_at, o.name AS organization_name,
                   coalesce(ip.full_name, iu.email) AS invited_by_name
            FROM organization_invitations i
            JOIN roles r ON r.id = i.role_id
            JOIN organizations o ON o.id = i.organization_id
            JOIN users iu ON iu.id = i.invited_by
            LEFT JOIN user_profiles ip ON ip.user_id = iu.id
            """;

    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final RoleGrantPolicy grantPolicy;
    private final RoleAssignmentService assignmentService;
    private final SubscriptionService subscriptionService;
    private final ConfigurationService configurationService;
    private final NotificationSender notificationSender;
    private final TemplateRenderer templateRenderer;
    private final UserRepository userRepository;
    private final UserProfileRepository profileRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final AuthService authService;
    private final AuditService auditService;
    private final FinsureProperties properties;
    private final TransactionTemplate transactionTemplate;
    private final JdbcTemplate jdbc;

    // ------------------------------------------------------------------ administration (USER_MANAGE)

    @Transactional
    public InvitationDto create(CreateInvitationRequest request) {
        AuthorizedContext ctx = orgContext();
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        ScopeTarget target = assignmentService.resolveScope(ctx.organizationId(), request.scopeType(), request.scopeId());
        Role role = assignmentService.requireAssignableRole(ctx.organizationId(), request.roleId(), request.scopeType());
        grantPolicy.assertCanGrantRole(target.contextFor(ctx), role.getId(), role.getCode(), role.isSystem());

        Optional<User> existing = userRepository.findByEmailIgnoreCase(email);
        if (existing.isPresent()) {
            if (existing.get().getStatus() != UserStatus.ACTIVE) {
                throw BusinessException.badRequest("ACCOUNT_NOT_ACTIVE", "The account for this email is not active");
            }
            List<String> membership = jdbc.queryForList(
                    "SELECT status FROM organization_members WHERE organization_id = ? AND user_id = ?",
                    String.class, ctx.organizationId(), existing.get().getId());
            if (!membership.isEmpty() && !"REMOVED".equals(membership.get(0))) {
                throw BusinessException.conflict("ALREADY_MEMBER",
                        "This person is already a member. Assign roles from their member page.");
            }
        }
        expireStale(ctx.organizationId());
        Boolean pending = jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM organization_invitations
                                       WHERE organization_id = ? AND lower(email) = ? AND status = 'PENDING')""",
                Boolean.class, ctx.organizationId(), email);
        if (Boolean.TRUE.equals(pending)) {
            throw BusinessException.conflict("INVITATION_PENDING", "An invitation for this email is already pending");
        }
        subscriptionService.assertCanAddUsers(ctx.tenantId(), 1);

        String token = Tokens.newToken();
        int ttlHours = ttlHours(ctx);
        UUID id = jdbc.queryForObject("""
                        INSERT INTO organization_invitations (tenant_id, organization_id, email, full_name, token_hash, role_id,
                                                              scope_type, scope_id, expires_at, invited_by, created_by, updated_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""",
                UUID.class, ctx.tenantId(), ctx.organizationId(), email, blankToNull(request.fullName()),
                Tokens.sha256(token), role.getId(), target.type().name(), target.scopeId(),
                Timestamp.from(Instant.now().plusSeconds(ttlHours * 3600L)), ctx.userId(), ctx.userId(), ctx.userId());
        InvitationDto dto = load(ctx, id);
        send(dto, token, ttlHours);
        audit(ctx, "INVITATION_CREATED", id, Map.of("email", email, "role", role.getCode(),
                "scopeType", target.type().name()));
        return dto;
    }

    @Transactional(readOnly = true)
    public List<InvitationDto> list(String status) {
        AuthorizedContext ctx = orgContext();
        String filter = StringUtils.hasText(status) ? status.toUpperCase(Locale.ROOT) : null;
        return jdbc.query(SELECT_INVITATION + " WHERE i.organization_id = ? ORDER BY i.created_at DESC",
                        InvitationService::row, ctx.organizationId()).stream()
                .map(InvitationRow::toDto)
                .filter(d -> filter == null || filter.equals(d.status()))
                .toList();
    }

    /** Issues a new token (the old link stops working) and extends the expiry. */
    @Transactional
    public InvitationDto resend(UUID id) {
        AuthorizedContext ctx = orgContext();
        InvitationRow inv = lock(ctx, id);
        if (!"PENDING".equals(inv.status()) && !"EXPIRED".equals(inv.status())) {
            throw BusinessException.badRequest("INVITATION_CLOSED", "Only pending or expired invitations can be resent");
        }
        Role role = assignmentService.requireAssignableRole(ctx.organizationId(), inv.roleId(), ScopeType.valueOf(inv.scopeType()));
        ScopeTarget target = assignmentService.resolveScope(ctx.organizationId(), ScopeType.valueOf(inv.scopeType()), inv.scopeId());
        grantPolicy.assertCanGrantRole(target.contextFor(ctx), role.getId(), role.getCode(), role.isSystem());
        if ("EXPIRED".equals(inv.effectiveStatus())) {
            // An expired invitation no longer holds a seat.
            jdbc.update("UPDATE organization_invitations SET status = 'EXPIRED' WHERE id = ?", id);
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                            SELECT EXISTS (SELECT 1 FROM organization_invitations
                                           WHERE organization_id = ? AND lower(email) = lower(?) AND status = 'PENDING')""",
                    Boolean.class, ctx.organizationId(), inv.email()))) {
                throw BusinessException.conflict("INVITATION_PENDING", "Another invitation for this email is pending");
            }
            subscriptionService.assertCanAddUsers(ctx.tenantId(), 1);
        }
        String token = Tokens.newToken();
        int ttlHours = ttlHours(ctx);
        jdbc.update("""
                        UPDATE organization_invitations SET token_hash = ?, status = 'PENDING', expires_at = ?,
                               updated_at = now(), updated_by = ?, version = version + 1
                        WHERE id = ?""",
                Tokens.sha256(token), Timestamp.from(Instant.now().plusSeconds(ttlHours * 3600L)), ctx.userId(), id);
        InvitationDto dto = load(ctx, id);
        send(dto, token, ttlHours);
        audit(ctx, "INVITATION_RESENT", id, Map.of("email", inv.email()));
        return dto;
    }

    @Transactional
    public void cancel(UUID id) {
        AuthorizedContext ctx = orgContext();
        InvitationRow inv = lock(ctx, id);
        if (!"PENDING".equals(inv.status())) {
            throw BusinessException.badRequest("INVITATION_CLOSED", "Only pending invitations can be cancelled");
        }
        jdbc.update("""
                UPDATE organization_invitations SET status = 'CANCELLED', updated_at = now(), updated_by = ?, version = version + 1
                WHERE id = ?""", ctx.userId(), id);
        audit(ctx, "INVITATION_CANCELLED", id, Map.of("email", inv.email()));
    }

    // ------------------------------------------------------------------ public (token holder)

    @Transactional(readOnly = true)
    public InvitationPreview preview(String token) {
        InvitationRow inv = findValid(token, false);
        boolean existing = userRepository.existsByEmailIgnoreCase(inv.email());
        return new InvitationPreview(inv.email(), inv.fullName(), inv.organizationName(), inv.invitedByName(),
                inv.roleName(), inv.scopeType(), inv.scopeName(), existing, inv.expiresAt());
    }

    /** Accepts the invitation, then logs the user in (session created after the transaction commits). */
    public MeResponse accept(AcceptInvitationRequest request, HttpServletRequest httpRequest) {
        User user = transactionTemplate.execute(status -> acceptInTransaction(request));
        authService.startSession(user, httpRequest, ClientInfo.from(httpRequest));
        return authService.me(user.getId());
    }

    private User acceptInTransaction(AcceptInvitationRequest request) {
        InvitationRow inv = findValid(request.token(), true);
        User user = userRepository.findByEmailIgnoreCase(inv.email()).map(existing -> {
            if (!passwordEncoder.matches(request.password(), existing.getPasswordHash())) {
                throw new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS",
                        "An account with this email exists. Enter its current password to accept.");
            }
            if (existing.getStatus() != UserStatus.ACTIVE) {
                throw BusinessException.badRequest("ACCOUNT_NOT_ACTIVE", "This account is not active");
            }
            return existing;
        }).orElseGet(() -> createAccount(inv, request));

        List<String> membership = jdbc.queryForList(
                "SELECT status FROM organization_members WHERE organization_id = ? AND user_id = ?",
                String.class, inv.organizationId(), user.getId());
        if (!membership.isEmpty() && "SUSPENDED".equals(membership.get(0))) {
            throw BusinessException.conflict("MEMBER_SUSPENDED", "Your membership in this organization is suspended");
        }
        Boolean orgActive = jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM organizations o JOIN tenants t ON t.id = o.tenant_id
                                       WHERE o.id = ? AND o.status = 'ACTIVE' AND t.status = 'ACTIVE')""",
                Boolean.class, inv.organizationId());
        if (!Boolean.TRUE.equals(orgActive)) {
            throw invalidInvitation();
        }
        ScopeType scope = ScopeType.valueOf(inv.scopeType());
        Role role = assignmentService.requireAssignableRole(inv.organizationId(), inv.roleId(), scope);
        ScopeTarget target = assignmentService.resolveScope(inv.organizationId(), scope, inv.scopeId());

        assignmentService.addOrganizationMember(inv.tenantId(), inv.organizationId(), user.getId(), false, user.getId());
        assignmentService.assign(inv.tenantId(), inv.organizationId(), target, user.getId(), role, user.getId());
        jdbc.update("""
                UPDATE organization_invitations SET status = 'ACCEPTED', accepted_user_id = ?, accepted_at = now(),
                       updated_at = now(), updated_by = ?, version = version + 1
                WHERE id = ?""", user.getId(), user.getId(), inv.id());

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("invitationId", inv.id());
        details.put("role", role.getCode());
        details.put("scopeType", inv.scopeType());
        details.put("scopeId", inv.scopeId());
        auditService.record(AuditEvent.builder().tenantId(inv.tenantId()).organizationId(inv.organizationId())
                .actorUserId(user.getId()).category(AuditCategory.SECURITY).action("INVITATION_ACCEPTED")
                .entityType("user").entityId(user.getId()).details(details).build());
        return user;
    }

    private User createAccount(InvitationRow inv, AcceptInvitationRequest request) {
        String fullName = StringUtils.hasText(request.fullName()) ? request.fullName().trim() : inv.fullName();
        if (!StringUtils.hasText(fullName)) {
            throw BusinessException.badRequest("NAME_REQUIRED", "Enter your full name");
        }
        passwordPolicy.validate(request.password());
        User user = new User();
        user.setEmail(inv.email());
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setPasswordChangedAt(Instant.now());
        user = userRepository.saveAndFlush(user);
        UserProfile profile = new UserProfile();
        profile.setUserId(user.getId());
        profile.setFullName(fullName);
        profile.setMobile(blankToNull(request.mobile()));
        profileRepository.save(profile);
        return user;
    }

    // ------------------------------------------------------------------ helpers

    private AuthorizedContext orgContext() {
        AuthorizedContext ctx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        authorizationService.require(ctx, "USER_MANAGE");
        return ctx;
    }

    /** A pending, unexpired invitation for the token (same error for unknown, used, cancelled or expired). */
    private InvitationRow findValid(String token, boolean forUpdate) {
        List<InvitationRow> rows = jdbc.query(SELECT_INVITATION
                        + " WHERE i.token_hash = ? AND i.status = 'PENDING' AND i.expires_at > now()"
                        + (forUpdate ? " FOR UPDATE OF i" : ""),
                InvitationService::row, Tokens.sha256(token.trim()));
        if (rows.isEmpty()) {
            throw invalidInvitation();
        }
        return rows.get(0);
    }

    private InvitationRow lock(AuthorizedContext ctx, UUID id) {
        return jdbc.query(SELECT_INVITATION + " WHERE i.id = ? AND i.organization_id = ? FOR UPDATE OF i",
                        InvitationService::row, id, ctx.organizationId())
                .stream().findFirst()
                .orElseThrow(() -> BusinessException.notFound("Invitation"));
    }

    private InvitationDto load(AuthorizedContext ctx, UUID id) {
        return jdbc.query(SELECT_INVITATION + " WHERE i.id = ? AND i.organization_id = ?",
                        InvitationService::row, id, ctx.organizationId())
                .stream().findFirst().map(InvitationRow::toDto)
                .orElseThrow(() -> BusinessException.notFound("Invitation"));
    }

    private void expireStale(UUID orgId) {
        jdbc.update("""
                UPDATE organization_invitations SET status = 'EXPIRED', updated_at = now()
                WHERE organization_id = ? AND status = 'PENDING' AND expires_at <= now()""", orgId);
    }

    private int ttlHours(AuthorizedContext ctx) {
        return configurationService.getInt("security.invitation_ttl_hours",
                new ConfigChain(null, null, null, ctx.organizationId()));
    }

    private void send(InvitationDto inv, String token, int ttlHours) {
        String link = properties.getFrontend().getBaseUrl() + "/accept-invitation?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8);
        String organizationName = jdbc.queryForObject("SELECT o.name FROM organizations o JOIN organization_invitations i "
                + "ON i.organization_id = o.id WHERE i.id = ?", String.class, inv.id());
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("name", inv.fullName() != null ? inv.fullName() : inv.email());
        vars.put("inviterName", inv.invitedByName());
        vars.put("organizationName", organizationName);
        vars.put("roleName", inv.roleName() + " (" + inv.scopeName() + ")");
        vars.put("acceptLink", link);
        vars.put("expiryHours", String.valueOf(ttlHours));
        UUID tenantId = jdbc.queryForObject("SELECT tenant_id FROM organization_invitations WHERE id = ?", UUID.class, inv.id());
        TemplateRenderer.Rendered message = templateRenderer.render("INVITATION", "EMAIL", tenantId, vars);
        notificationSender.sendEmail(inv.email(), message.subject(), message.body());
    }

    private void audit(AuthorizedContext ctx, String action, UUID invitationId, Map<String, Object> details) {
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .actorUserId(ctx.userId()).category(AuditCategory.SECURITY).action(action).entityType("invitation")
                .entityId(invitationId).details(details).build());
    }

    private static BusinessException invalidInvitation() {
        return BusinessException.badRequest("INVALID_INVITATION", "This invitation link is invalid or has expired");
    }

    private static String blankToNull(String v) {
        return StringUtils.hasText(v) ? v.trim() : null;
    }

    private record InvitationRow(UUID id, UUID tenantId, UUID organizationId, String email, String fullName, UUID roleId,
                                 String roleName, String roleCode, boolean roleSystem, String roleStatus, String scopeType,
                                 UUID scopeId, String scopeName, String status, String effectiveStatus, Instant expiresAt,
                                 Instant createdAt, Instant acceptedAt, String organizationName, String invitedByName) {

        InvitationDto toDto() {
            return new InvitationDto(id, email, fullName, roleId, roleName, scopeType, scopeId, scopeName, effectiveStatus,
                    expiresAt, invitedByName, createdAt, acceptedAt);
        }
    }

    private static InvitationRow row(ResultSet rs, int i) throws SQLException {
        return new InvitationRow(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                rs.getObject("organization_id", UUID.class), rs.getString("email"), rs.getString("full_name"),
                rs.getObject("role_id", UUID.class), rs.getString("role_name"), rs.getString("role_code"),
                rs.getBoolean("role_system"), rs.getString("role_status"), rs.getString("scope_type"),
                rs.getObject("scope_id", UUID.class), rs.getString("scope_name"),
                rs.getString("status"), rs.getString("effective_status"), rs.getTimestamp("expires_at").toInstant(),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("accepted_at") == null ? null : rs.getTimestamp("accepted_at").toInstant(),
                rs.getString("organization_name"), rs.getString("invited_by_name"));
    }
}
