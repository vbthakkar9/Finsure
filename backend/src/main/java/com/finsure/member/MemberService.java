package com.finsure.member;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizationRepository;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.authorization.RoleGrantPolicy;
import com.finsure.authorization.ScopeType;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.member.dto.MemberDtos.AssignRoleRequest;
import com.finsure.member.dto.MemberDtos.AssignmentDto;
import com.finsure.member.dto.MemberDtos.MemberDetailDto;
import com.finsure.member.dto.MemberDtos.MemberDto;
import com.finsure.member.dto.MemberDtos.RoleBadge;
import com.finsure.role.Role;
import com.finsure.role.RoleAssignmentService;
import com.finsure.role.RoleAssignmentService.Assignment;
import com.finsure.role.RoleAssignmentService.ScopeTarget;
import com.finsure.security.principal.SecurityUtils;
import com.finsure.security.session.SessionService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Members of the selected organization: listing, status changes (suspend, reactivate, remove)
 * and role assignments at organization, company and store scope.
 *
 * <p>Status changes take effect on the member's next request because every authorization
 * check requires an ACTIVE membership (no caching). When a member is left without any active
 * membership, their sessions are revoked as well.
 */
@Service
@RequiredArgsConstructor
public class MemberService {

    private static final String MEMBER_COLUMNS = """
            SELECT om.user_id, u.email, up.full_name, up.mobile, om.status, om.is_owner, om.joined_at, u.last_login_at
            FROM organization_members om
            JOIN users u ON u.id = om.user_id
            LEFT JOIN user_profiles up ON up.user_id = u.id
            """;

    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final AuthorizationRepository authorizationRepository;
    private final RoleGrantPolicy grantPolicy;
    private final RoleAssignmentService assignmentService;
    private final SessionService sessionService;
    private final AuditService auditService;
    private final NamedParameterJdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public PageResponse<MemberDto> list(String status, String query, UUID roleId, UUID storeId, int page, int size) {
        AuthorizedContext ctx = orgContext("USER_VIEW");
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 0);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", ctx.organizationId())
                .addValue("status", StringUtils.hasText(status) ? status.toUpperCase(Locale.ROOT) : null, Types.VARCHAR)
                .addValue("q", StringUtils.hasText(query) ? "%" + query.trim().toLowerCase(Locale.ROOT) + "%" : null, Types.VARCHAR)
                .addValue("roleId", roleId, Types.OTHER)
                .addValue("storeId", storeId, Types.OTHER)
                .addValue("limit", safeSize)
                .addValue("offset", (long) safePage * safeSize);
        String where = """
                WHERE om.organization_id = :orgId
                  AND (CAST(:status AS varchar) IS NULL AND om.status <> 'REMOVED' OR om.status = CAST(:status AS varchar))
                  AND (CAST(:q AS varchar) IS NULL OR lower(u.email) LIKE CAST(:q AS varchar)
                       OR lower(coalesce(up.full_name, '')) LIKE CAST(:q AS varchar))
                  AND (CAST(:roleId AS uuid) IS NULL
                       OR EXISTS (SELECT 1 FROM user_roles ur WHERE ur.user_id = om.user_id AND ur.organization_id = om.organization_id
                                  AND ur.role_id = CAST(:roleId AS uuid))
                       OR EXISTS (SELECT 1 FROM user_company_roles ucr JOIN companies c ON c.id = ucr.company_id
                                  WHERE ucr.user_id = om.user_id AND c.organization_id = om.organization_id
                                  AND ucr.role_id = CAST(:roleId AS uuid))
                       OR EXISTS (SELECT 1 FROM user_store_roles usr JOIN stores s ON s.id = usr.store_id
                                  WHERE usr.user_id = om.user_id AND s.organization_id = om.organization_id
                                  AND usr.role_id = CAST(:roleId AS uuid)))
                  AND (CAST(:storeId AS uuid) IS NULL
                       OR EXISTS (SELECT 1 FROM user_roles ur WHERE ur.user_id = om.user_id AND ur.organization_id = om.organization_id)
                       OR EXISTS (SELECT 1 FROM user_company_roles ucr JOIN stores s ON s.company_id = ucr.company_id
                                  WHERE ucr.user_id = om.user_id AND s.id = CAST(:storeId AS uuid) AND s.organization_id = om.organization_id)
                       OR EXISTS (SELECT 1 FROM user_store_roles usr JOIN stores s ON s.id = usr.store_id
                                  WHERE usr.user_id = om.user_id AND usr.store_id = CAST(:storeId AS uuid)
                                  AND s.organization_id = om.organization_id))
                """;
        Long total = jdbc.queryForObject("SELECT count(*) FROM organization_members om JOIN users u ON u.id = om.user_id "
                + "LEFT JOIN user_profiles up ON up.user_id = u.id " + where, params, Long.class);
        List<MemberRow> rows = jdbc.query(MEMBER_COLUMNS + where
                        + " ORDER BY om.is_owner DESC, lower(coalesce(up.full_name, u.email)) LIMIT :limit OFFSET :offset",
                params, MemberService::memberRow);
        List<MemberDto> items = rows.stream().map(r -> r.toDto(badges(ctx.organizationId(), r.userId()))).toList();
        long totalItems = total == null ? 0 : total;
        return new PageResponse<>(items, safePage, safeSize, totalItems, (int) ((totalItems + safeSize - 1) / safeSize));
    }

    @Transactional(readOnly = true)
    public MemberDetailDto get(UUID userId) {
        AuthorizedContext ctx = orgContext("USER_VIEW");
        return detail(ctx, userId);
    }

    @Transactional
    public MemberDetailDto suspend(UUID userId) {
        AuthorizedContext ctx = orgContext("USER_MANAGE");
        MemberRow member = loadMember(ctx, userId);
        grantPolicy.assertCanManageMember(ctx, userId);
        if (!"ACTIVE".equals(member.status())) {
            throw BusinessException.badRequest("MEMBER_NOT_ACTIVE", "Only active members can be suspended");
        }
        setStatus(ctx, userId, "SUSPENDED");
        int revoked = revokeSessionsIfNoActiveMembership(userId);
        audit(ctx, "MEMBER_SUSPENDED", userId, Map.of("status", member.status()), Map.of("status", "SUSPENDED"),
                Map.of("sessionsRevoked", revoked));
        return detail(ctx, userId);
    }

    @Transactional
    public MemberDetailDto reactivate(UUID userId) {
        AuthorizedContext ctx = orgContext("USER_MANAGE");
        MemberRow member = loadMember(ctx, userId);
        grantPolicy.assertCanManageMember(ctx, userId);
        if (!"SUSPENDED".equals(member.status())) {
            throw BusinessException.badRequest("MEMBER_NOT_SUSPENDED", "Only suspended members can be reactivated");
        }
        setStatus(ctx, userId, "ACTIVE");
        audit(ctx, "MEMBER_REACTIVATED", userId, Map.of("status", member.status()), Map.of("status", "ACTIVE"), null);
        return detail(ctx, userId);
    }

    /** Removes the member from the organization, deleting all their roles in it. */
    @Transactional
    public void remove(UUID userId) {
        AuthorizedContext ctx = orgContext("USER_MANAGE");
        MemberRow member = loadMember(ctx, userId);
        grantPolicy.assertCanManageMember(ctx, userId);
        List<AssignmentDto> before = assignmentDtos(ctx.organizationId(), userId);
        assignmentService.revokeAllInOrganization(ctx.organizationId(), userId, ctx.userId());
        setStatus(ctx, userId, "REMOVED");
        int revoked = revokeSessionsIfNoActiveMembership(userId);
        audit(ctx, "MEMBER_REMOVED", userId, Map.of("status", member.status(), "assignments", before),
                Map.of("status", "REMOVED"), Map.of("sessionsRevoked", revoked));
    }

    @Transactional
    public MemberDetailDto assignRole(UUID userId, AssignRoleRequest request) {
        AuthorizedContext ctx = orgContext("USER_MANAGE");
        MemberRow member = loadMember(ctx, userId);
        if ("REMOVED".equals(member.status())) {
            throw BusinessException.badRequest("MEMBER_REMOVED", "This member was removed. Invite them again.");
        }
        grantPolicy.assertCanManageMember(ctx, userId);
        ScopeTarget target = assignmentService.resolveScope(ctx.organizationId(), request.scopeType(), request.scopeId());
        Role role = assignmentService.requireAssignableRole(ctx.organizationId(), request.roleId(), request.scopeType());
        grantPolicy.assertCanGrantRole(target.contextFor(ctx), role.getId(), role.getCode(), role.isSystem());
        if (!assignmentService.assign(ctx.tenantId(), ctx.organizationId(), target, userId, role, ctx.userId())) {
            throw BusinessException.conflict("ROLE_ALREADY_ASSIGNED", "The member already has this role here");
        }
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("role", role.getCode());
        after.put("scopeType", target.type().name());
        after.put("scopeId", target.scopeId());
        audit(ctx, "ROLE_ASSIGNED", userId, null, after, null);
        return detail(ctx, userId);
    }

    @Transactional
    public MemberDetailDto revokeRole(UUID userId, ScopeType scopeType, UUID assignmentId) {
        AuthorizedContext ctx = orgContext("USER_MANAGE");
        loadMember(ctx, userId);
        grantPolicy.assertCanManageMember(ctx, userId);
        Assignment assignment = assignmentService.findAssignment(ctx.organizationId(), userId, scopeType, assignmentId)
                .orElseThrow(() -> BusinessException.notFound("Role assignment"));
        AuthorizedContext actorAtScope = new AuthorizedContext(ctx.userId(), ctx.tenantId(), ctx.organizationId(),
                assignment.companyId(), assignment.storeId());
        grantPolicy.assertCanGrantRole(actorAtScope, assignment.roleId(), assignment.roleCode(), assignment.roleSystem());
        assignmentService.revoke(assignment, userId, ctx.userId());
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("role", assignment.roleCode());
        before.put("scopeType", assignment.scopeType().name());
        before.put("scopeId", assignment.scopeId());
        audit(ctx, "ROLE_REVOKED", userId, before, null, null);
        return detail(ctx, userId);
    }

    // ------------------------------------------------------------------ helpers

    private AuthorizedContext orgContext(String permission) {
        AuthorizedContext ctx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        authorizationService.require(ctx, permission);
        return ctx;
    }

    private MemberDetailDto detail(AuthorizedContext ctx, UUID userId) {
        MemberRow member = loadMember(ctx, userId);
        boolean manageable;
        try {
            grantPolicy.assertCanManageMember(ctx, userId);
            manageable = authorizationService.can(ctx, "USER_MANAGE");
        } catch (BusinessException ex) {
            manageable = false;
        }
        return new MemberDetailDto(member.toDto(badges(ctx.organizationId(), userId)),
                assignmentDtos(ctx.organizationId(), userId), manageable);
    }

    private MemberRow loadMember(AuthorizedContext ctx, UUID userId) {
        return jdbc.query(MEMBER_COLUMNS + " WHERE om.organization_id = :orgId AND om.user_id = :userId",
                        new MapSqlParameterSource().addValue("orgId", ctx.organizationId()).addValue("userId", userId),
                        MemberService::memberRow)
                .stream().findFirst()
                .orElseThrow(() -> BusinessException.notFound("Member"));
    }

    private void setStatus(AuthorizedContext ctx, UUID userId, String status) {
        jdbc.update("""
                        UPDATE organization_members SET status = :status, updated_at = now(), updated_by = :actor,
                               version = version + 1
                        WHERE organization_id = :orgId AND user_id = :userId""",
                new MapSqlParameterSource().addValue("status", status).addValue("actor", ctx.userId())
                        .addValue("orgId", ctx.organizationId()).addValue("userId", userId));
    }

    /** Revokes all sessions when the user no longer has any active membership (and is not a platform admin). */
    private int revokeSessionsIfNoActiveMembership(UUID userId) {
        if (!authorizationRepository.activeOrganizationIds(userId).isEmpty()
                || authorizationRepository.isActivePlatformAdmin(userId)) {
            return 0;
        }
        return sessionService.revokeAll(userId, null);
    }

    private List<AssignmentDto> assignmentDtos(UUID orgId, UUID userId) {
        return assignmentService.assignments(orgId, userId).stream()
                .map(a -> new AssignmentDto(a.id(), a.scopeType().name(), a.scopeId(), a.companyId(), a.storeId(),
                        a.scopeName(), a.roleId(), a.roleCode(), a.roleName(), a.roleSystem(), a.roleStatus()))
                .toList();
    }

    private List<RoleBadge> badges(UUID orgId, UUID userId) {
        List<RoleBadge> result = new ArrayList<>();
        for (Assignment a : assignmentService.assignments(orgId, userId)) {
            result.add(new RoleBadge(a.scopeType().name(), a.scopeName(), a.roleName()));
        }
        return result;
    }

    private void audit(AuthorizedContext ctx, String action, UUID userId, Object before, Object after,
                       Map<String, Object> details) {
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .actorUserId(ctx.userId()).category(AuditCategory.SECURITY).action(action).entityType("user")
                .entityId(userId).before(before).after(after).details(details).build());
    }

    private record MemberRow(UUID userId, String email, String fullName, String mobile, String status, boolean owner,
                             Instant joinedAt, Instant lastLoginAt) {

        MemberDto toDto(List<RoleBadge> roles) {
            return new MemberDto(userId, email, fullName, mobile, status, owner, joinedAt, lastLoginAt, roles);
        }
    }

    private static MemberRow memberRow(ResultSet rs, int i) throws SQLException {
        return new MemberRow(rs.getObject("user_id", UUID.class), rs.getString("email"), rs.getString("full_name"),
                rs.getString("mobile"), rs.getString("status"), rs.getBoolean("is_owner"),
                instant(rs.getTimestamp("joined_at")), instant(rs.getTimestamp("last_login_at")));
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
