package com.finsure.role;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.authorization.RoleGrantPolicy;
import com.finsure.common.exception.BusinessException;
import com.finsure.role.dto.RoleDtos.CloneRoleRequest;
import com.finsure.role.dto.RoleDtos.CreateRoleRequest;
import com.finsure.role.dto.RoleDtos.PermissionDto;
import com.finsure.role.dto.RoleDtos.RoleDto;
import com.finsure.role.dto.RoleDtos.UpdateRoleRequest;
import com.finsure.security.principal.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Roles of an organization: the shared system roles (read-only) and the organization's own
 * custom roles. All operations run in the selected organization (validated context).
 */
@Service
@RequiredArgsConstructor
public class RoleService {

    private final RoleRepository roleRepository;
    private final RoleGrantPolicy grantPolicy;
    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final AuditService auditService;
    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public List<PermissionDto> permissionCatalogue() {
        AuthorizedContext ctx = orgContext("ROLE_VIEW");
        return jdbc.query("""
                        SELECT p.code, p.name, p.description, p.module_code, p.category, p.scope_level
                        FROM permissions p JOIN module_definitions md ON md.code = p.module_code
                        WHERE md.is_core OR EXISTS (SELECT 1 FROM organization_modules om
                              WHERE om.organization_id = ? AND om.module_code = p.module_code AND om.enabled)
                        ORDER BY md.display_order, p.category, p.code""",
                (rs, i) -> new PermissionDto(rs.getString("code"), rs.getString("name"), rs.getString("description"),
                        rs.getString("module_code"), rs.getString("category"), rs.getString("scope_level")),
                ctx.organizationId());
    }

    @Transactional(readOnly = true)
    public List<RoleDto> list() {
        AuthorizedContext ctx = orgContext("ROLE_VIEW");
        List<Role> roles = jdbc.query("""
                        SELECT id FROM roles WHERE is_system OR organization_id = ?
                        ORDER BY is_system DESC, CASE scope_level WHEN 'ORGANIZATION' THEN 0 WHEN 'COMPANY' THEN 1 ELSE 2 END, name""",
                (rs, i) -> rs.getObject("id", UUID.class), ctx.organizationId())
                .stream().map(id -> roleRepository.findById(id).orElseThrow()).toList();
        return roles.stream().map(r -> toDto(r, ctx.organizationId())).toList();
    }

    @Transactional(readOnly = true)
    public RoleDto get(UUID roleId) {
        AuthorizedContext ctx = orgContext("ROLE_VIEW");
        return toDto(load(roleId, ctx), ctx.organizationId());
    }

    @Transactional
    public RoleDto create(CreateRoleRequest request) {
        AuthorizedContext ctx = orgContext("ROLE_MANAGE");
        Set<String> permissions = normalize(request.permissions());
        grantPolicy.validatePermissionsForScope(ctx.organizationId(), request.scopeLevel(), permissions);
        grantPolicy.assertActorHolds(ctx, permissions);
        Role role = newRole(ctx, request.code(), request.name(), request.description(), request.scopeLevel());
        replacePermissions(role.getId(), permissions, ctx.userId());
        RoleDto dto = toDto(role, ctx.organizationId());
        audit(ctx, "ROLE_CREATED", role.getId(), null, dto);
        return dto;
    }

    @Transactional
    public RoleDto cloneRole(UUID sourceId, CloneRoleRequest request) {
        AuthorizedContext ctx = orgContext("ROLE_MANAGE");
        Role source = load(sourceId, ctx);
        Set<String> permissions = grantPolicy.rolePermissionCodes(source.getId());
        // Only keep permissions still available to the organization (modules can be disabled).
        permissions.retainAll(permissionCatalogueCodes(ctx.organizationId()));
        grantPolicy.assertActorHolds(ctx, permissions);
        Role role = newRole(ctx, request.code(), request.name(), source.getDescription(), source.getScopeLevel());
        replacePermissions(role.getId(), permissions, ctx.userId());
        RoleDto dto = toDto(role, ctx.organizationId());
        audit(ctx, "ROLE_CLONED", role.getId(), null, Map.of("source", source.getCode(), "role", dto));
        return dto;
    }

    @Transactional
    public RoleDto update(UUID roleId, UpdateRoleRequest request) {
        AuthorizedContext ctx = orgContext("ROLE_MANAGE");
        Role role = loadCustom(roleId, ctx);
        if (!role.getVersion().equals(request.version())) {
            throw new ObjectOptimisticLockingFailureException(Role.class, roleId);
        }
        RoleDto before = toDto(role, ctx.organizationId());
        Set<String> permissions = normalize(request.permissions());
        grantPolicy.validatePermissionsForScope(ctx.organizationId(), role.getScopeLevel(), permissions);
        Set<String> current = grantPolicy.rolePermissionCodes(roleId);
        // Granting new permissions requires holding them; changing a role also changes what its
        // holders can do, so removing permissions requires holding them too.
        Set<String> changed = new HashSet<>(permissions);
        changed.removeAll(current);
        Set<String> removed = new HashSet<>(current);
        removed.removeAll(permissions);
        changed.addAll(removed);
        grantPolicy.assertActorHolds(ctx, changed);

        role.setName(request.name().trim());
        role.setDescription(blankToNull(request.description()));
        role = roleRepository.saveAndFlush(role);
        replacePermissions(roleId, permissions, ctx.userId());
        RoleDto after = toDto(role, ctx.organizationId());
        audit(ctx, "ROLE_UPDATED", roleId, before, after);
        return after;
    }

    @Transactional
    public RoleDto setStatus(UUID roleId, boolean active) {
        AuthorizedContext ctx = orgContext("ROLE_MANAGE");
        Role role = loadCustom(roleId, ctx);
        grantPolicy.assertActorHolds(ctx, grantPolicy.rolePermissionCodes(roleId));
        String status = active ? "ACTIVE" : "INACTIVE";
        if (!status.equals(role.getStatus())) {
            role.setStatus(status);
            role = roleRepository.saveAndFlush(role);
            audit(ctx, active ? "ROLE_ACTIVATED" : "ROLE_DEACTIVATED", roleId, null, Map.of("code", role.getCode()));
        }
        return toDto(role, ctx.organizationId());
    }

    /** Deletes a custom role that has never been assigned or used in an invitation. */
    @Transactional
    public void delete(UUID roleId) {
        AuthorizedContext ctx = orgContext("ROLE_MANAGE");
        Role role = loadCustom(roleId, ctx);
        grantPolicy.assertActorHolds(ctx, grantPolicy.rolePermissionCodes(roleId));
        Long references = jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM user_roles WHERE role_id = ?)
                     + (SELECT count(*) FROM user_company_roles WHERE role_id = ?)
                     + (SELECT count(*) FROM user_store_roles WHERE role_id = ?)
                     + (SELECT count(*) FROM organization_invitations WHERE role_id = ?)""",
                Long.class, roleId, roleId, roleId, roleId);
        if (references != null && references > 0) {
            throw BusinessException.conflict("ROLE_IN_USE",
                    "This role is assigned to members or used by invitations. Deactivate it instead.");
        }
        RoleDto before = toDto(role, ctx.organizationId());
        roleRepository.delete(role);
        roleRepository.flush();
        audit(ctx, "ROLE_DELETED", roleId, before, null);
    }

    // ------------------------------------------------------------------ helpers

    private AuthorizedContext orgContext(String permission) {
        AuthorizedContext ctx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        authorizationService.require(ctx, permission);
        return ctx;
    }

    private Role load(UUID roleId, AuthorizedContext ctx) {
        return roleRepository.findById(roleId)
                .filter(r -> r.isSystem() || ctx.organizationId().equals(r.getOrganizationId()))
                .orElseThrow(() -> BusinessException.notFound("Role"));
    }

    private Role loadCustom(UUID roleId, AuthorizedContext ctx) {
        Role role = load(roleId, ctx);
        if (role.isSystem()) {
            throw BusinessException.badRequest("SYSTEM_ROLE_READ_ONLY", "System roles cannot be changed. Clone it to customize.");
        }
        return role;
    }

    private Role newRole(AuthorizedContext ctx, String requestedCode, String name, String description, String scope) {
        String code = StringUtils.hasText(requestedCode) ? requestedCode.trim() : generateCode(name, ctx.organizationId());
        if (codeTaken(code, ctx.organizationId())) {
            throw BusinessException.conflict("ROLE_CODE_EXISTS", "Role code " + code + " is already used");
        }
        Role role = new Role();
        role.setTenantId(ctx.tenantId());
        role.setOrganizationId(ctx.organizationId());
        role.setCode(code);
        role.setName(name.trim());
        role.setDescription(blankToNull(description));
        role.setScopeLevel(scope);
        role.setSystem(false);
        return roleRepository.saveAndFlush(role);
    }

    private boolean codeTaken(String code, UUID orgId) {
        Boolean taken = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM roles WHERE upper(code) = upper(?) AND (is_system OR organization_id = ?))""",
                Boolean.class, code, orgId);
        return Boolean.TRUE.equals(taken);
    }

    private String generateCode(String name, UUID orgId) {
        String base = name.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (base.isEmpty() || !Character.isLetter(base.charAt(0))) {
            base = "ROLE_" + base;
        }
        base = base.length() > 44 ? base.substring(0, 44) : base;
        String code = base;
        for (int i = 2; codeTaken(code, orgId); i++) {
            code = base + "_" + i;
        }
        return code;
    }

    private void replacePermissions(UUID roleId, Collection<String> codes, UUID actorId) {
        jdbc.update("DELETE FROM role_permissions WHERE role_id = ?", roleId);
        for (String code : codes) {
            jdbc.update("""
                    INSERT INTO role_permissions (role_id, permission_id, created_by)
                    SELECT ?, id, ? FROM permissions WHERE code = ?""", roleId, actorId, code);
        }
    }

    private Set<String> permissionCatalogueCodes(UUID orgId) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT p.code FROM permissions p JOIN module_definitions md ON md.code = p.module_code
                WHERE md.is_core OR EXISTS (SELECT 1 FROM organization_modules om
                      WHERE om.organization_id = ? AND om.module_code = p.module_code AND om.enabled)""",
                String.class, orgId));
    }

    private RoleDto toDto(Role role, UUID orgId) {
        Long assigned = jdbc.queryForObject("""
                SELECT count(DISTINCT user_id) FROM (
                    SELECT user_id FROM user_roles WHERE role_id = ? AND organization_id = ?
                    UNION ALL
                    SELECT ucr.user_id FROM user_company_roles ucr JOIN companies c ON c.id = ucr.company_id
                    WHERE ucr.role_id = ? AND c.organization_id = ?
                    UNION ALL
                    SELECT usr.user_id FROM user_store_roles usr JOIN stores s ON s.id = usr.store_id
                    WHERE usr.role_id = ? AND s.organization_id = ?) x""",
                Long.class, role.getId(), orgId, role.getId(), orgId, role.getId(), orgId);
        return new RoleDto(role.getId(), role.getCode(), role.getName(), role.getDescription(), role.getScopeLevel(),
                role.isSystem(), role.getStatus(), new TreeSet<>(grantPolicy.rolePermissionCodes(role.getId())).stream().toList(),
                assigned == null ? 0 : assigned, role.getVersion() == null ? 0 : role.getVersion());
    }

    private void audit(AuthorizedContext ctx, String action, UUID roleId, Object before, Object after) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("roleId", roleId);
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .actorUserId(ctx.userId()).category(AuditCategory.SECURITY).action(action).entityType("role")
                .entityId(roleId).before(before).after(after).details(details).build());
    }

    private static Set<String> normalize(Collection<String> codes) {
        Set<String> result = new TreeSet<>();
        codes.forEach(c -> result.add(c.trim().toUpperCase(Locale.ROOT)));
        return result;
    }

    private static String blankToNull(String v) {
        return StringUtils.hasText(v) ? v.trim() : null;
    }
}
