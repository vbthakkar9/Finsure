package com.finsure.role;

import com.finsure.authorization.AuthorizationRepository;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.ContextAccessDeniedException;
import com.finsure.authorization.ScopeType;
import com.finsure.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Creates memberships and scoped role assignments. Callers are responsible for authorizing
 * the operation. This service only enforces structural rules (role scope, role ownership,
 * scope ids belonging to the organization).
 */
@Service
@RequiredArgsConstructor
public class RoleAssignmentService {

    private final RoleRepository roleRepository;
    private final AuthorizationRepository authorizationRepository;
    private final JdbcTemplate jdbc;

    /** A validated assignment scope inside one organization. */
    public record ScopeTarget(ScopeType type, UUID companyId, UUID storeId, String name) {

        public UUID scopeId() {
            return switch (type) {
                case ORGANIZATION -> null;
                case COMPANY -> companyId;
                case STORE -> storeId;
            };
        }

        /** The actor's context at this scope (for permission checks at the target scope). */
        public AuthorizedContext contextFor(AuthorizedContext orgContext) {
            return new AuthorizedContext(orgContext.userId(), orgContext.tenantId(), orgContext.organizationId(),
                    companyId, storeId);
        }
    }

    /** Validates that the company/store belongs to the organization and is active. */
    public ScopeTarget resolveScope(UUID organizationId, ScopeType type, UUID scopeId) {
        return switch (type) {
            case ORGANIZATION -> new ScopeTarget(ScopeType.ORGANIZATION, null, null,
                    jdbc.queryForObject("SELECT name FROM organizations WHERE id = ?", String.class, organizationId));
            case COMPANY -> {
                if (scopeId == null) {
                    throw BusinessException.badRequest("SCOPE_REQUIRED", "Select a company");
                }
                authorizationRepository.findCompany(scopeId).filter(c -> c.organizationId().equals(organizationId))
                        .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.COMPANY, scopeId));
                String name = jdbc.queryForList("SELECT name FROM companies WHERE id = ? AND status = 'ACTIVE'",
                        String.class, scopeId).stream().findFirst()
                        .orElseThrow(() -> BusinessException.badRequest("SCOPE_INACTIVE", "The company is not active"));
                yield new ScopeTarget(ScopeType.COMPANY, scopeId, null, name);
            }
            case STORE -> {
                if (scopeId == null) {
                    throw BusinessException.badRequest("SCOPE_REQUIRED", "Select a store");
                }
                AuthorizationRepository.StoreRef store = authorizationRepository.findStore(scopeId)
                        .filter(s -> s.organizationId().equals(organizationId))
                        .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.STORE, scopeId));
                String name = jdbc.queryForList("SELECT name || ' (' || code || ')' FROM stores WHERE id = ? AND status = 'ACTIVE'",
                        String.class, scopeId).stream().findFirst()
                        .orElseThrow(() -> BusinessException.badRequest("SCOPE_INACTIVE", "The store is not active"));
                yield new ScopeTarget(ScopeType.STORE, store.companyId(), store.id(), name);
            }
        };
    }

    /** A role usable in the organization (system or its own), active, and assignable at the scope. */
    public Role requireAssignableRole(UUID organizationId, UUID roleId, ScopeType scope) {
        Role role = roleRepository.findById(roleId)
                .filter(r -> r.isSystem() || organizationId.equals(r.getOrganizationId()))
                .orElseThrow(() -> BusinessException.notFound("Role"));
        if (!"ACTIVE".equals(role.getStatus())) {
            throw BusinessException.badRequest("ROLE_INACTIVE", "Role " + role.getName() + " is not active");
        }
        if (!scope.name().equals(role.getScopeLevel())) {
            throw BusinessException.badRequest("ROLE_SCOPE_MISMATCH",
                    "Role " + role.getName() + " can only be assigned at " + role.getScopeLevel().toLowerCase() + " level");
        }
        return role;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void addOrganizationMember(UUID tenantId, UUID orgId, UUID userId, boolean owner, UUID actorId) {
        jdbc.update("""
                        INSERT INTO organization_members (tenant_id, organization_id, user_id, status, is_owner, joined_at, created_by, updated_by)
                        VALUES (?, ?, ?, 'ACTIVE', ?, now(), ?, ?)
                        ON CONFLICT (organization_id, user_id) DO UPDATE
                            SET status = 'ACTIVE', joined_at = now(), updated_at = now(), updated_by = EXCLUDED.updated_by,
                                version = organization_members.version + 1""",
                tenantId, orgId, userId, owner, actorId, actorId);
    }

    /** Assigns a role at a validated scope. Returns false if the user already had it there. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean assign(UUID tenantId, UUID orgId, ScopeTarget target, UUID userId, Role role, UUID actorId) {
        if (!target.type().name().equals(role.getScopeLevel())) {
            throw BusinessException.badRequest("ROLE_SCOPE_MISMATCH", "Role " + role.getName() + " cannot be assigned here");
        }
        return switch (target.type()) {
            case ORGANIZATION -> jdbc.update("""
                            INSERT INTO user_roles (tenant_id, organization_id, user_id, role_id, created_by)
                            VALUES (?, ?, ?, ?, ?) ON CONFLICT (organization_id, user_id, role_id) DO NOTHING""",
                    tenantId, orgId, userId, role.getId(), actorId) > 0;
            case COMPANY -> {
                jdbc.update("""
                                INSERT INTO company_members (tenant_id, company_id, user_id, status, created_by, updated_by)
                                VALUES (?, ?, ?, 'ACTIVE', ?, ?)
                                ON CONFLICT (company_id, user_id) DO UPDATE SET status = 'ACTIVE', updated_at = now()""",
                        tenantId, target.companyId(), userId, actorId, actorId);
                yield jdbc.update("""
                                INSERT INTO user_company_roles (tenant_id, company_id, user_id, role_id, created_by)
                                VALUES (?, ?, ?, ?, ?) ON CONFLICT (company_id, user_id, role_id) DO NOTHING""",
                        tenantId, target.companyId(), userId, role.getId(), actorId) > 0;
            }
            case STORE -> {
                jdbc.update("""
                                INSERT INTO store_members (tenant_id, store_id, user_id, status, created_by, updated_by)
                                VALUES (?, ?, ?, 'ACTIVE', ?, ?)
                                ON CONFLICT (store_id, user_id) DO UPDATE SET status = 'ACTIVE', updated_at = now()""",
                        tenantId, target.storeId(), userId, actorId, actorId);
                yield jdbc.update("""
                                INSERT INTO user_store_roles (tenant_id, store_id, user_id, role_id, created_by)
                                VALUES (?, ?, ?, ?, ?) ON CONFLICT (store_id, user_id, role_id) DO NOTHING""",
                        tenantId, target.storeId(), userId, role.getId(), actorId) > 0;
            }
        };
    }

    /** Assigns a system role by code (registration and onboarding). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void assignOrganizationRole(UUID tenantId, UUID orgId, UUID userId, String roleCode, UUID actorId) {
        Role role = requireSystemRole(roleCode);
        assign(tenantId, orgId, new ScopeTarget(ScopeType.ORGANIZATION, null, null, null), userId, role, actorId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void assignCompanyRole(UUID tenantId, UUID orgId, UUID companyId, UUID userId, String roleCode, UUID actorId) {
        Role role = requireSystemRole(roleCode);
        assign(tenantId, orgId, new ScopeTarget(ScopeType.COMPANY, companyId, null, null), userId, role, actorId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void assignStoreRole(UUID tenantId, UUID orgId, UUID storeId, UUID userId, String roleCode, UUID actorId) {
        Role role = requireSystemRole(roleCode);
        UUID companyId = jdbc.queryForObject("SELECT company_id FROM stores WHERE id = ?", UUID.class, storeId);
        assign(tenantId, orgId, new ScopeTarget(ScopeType.STORE, companyId, storeId, null), userId, role, actorId);
    }

    /** One role assignment of a user inside an organization. */
    public record Assignment(UUID id, ScopeType scopeType, UUID companyId, UUID storeId, String scopeName,
                             UUID roleId, String roleCode, String roleName, boolean roleSystem, String roleStatus) {

        public UUID scopeId() {
            return switch (scopeType) {
                case ORGANIZATION -> null;
                case COMPANY -> companyId;
                case STORE -> storeId;
            };
        }
    }

    /** All role assignments of the user in the organization (organization, company and store level). */
    public List<Assignment> assignments(UUID orgId, UUID userId) {
        return jdbc.query("""
                        SELECT ur.id, 'ORGANIZATION' AS scope_type, NULL::uuid AS company_id, NULL::uuid AS store_id,
                               o.name AS scope_name, r.id AS role_id, r.code, r.name, r.is_system, r.status, 0 AS ord
                        FROM user_roles ur JOIN roles r ON r.id = ur.role_id JOIN organizations o ON o.id = ur.organization_id
                        WHERE ur.organization_id = ? AND ur.user_id = ?
                        UNION ALL
                        SELECT ucr.id, 'COMPANY', c.id, NULL::uuid, c.name, r.id, r.code, r.name, r.is_system, r.status, 1
                        FROM user_company_roles ucr JOIN roles r ON r.id = ucr.role_id
                        JOIN companies c ON c.id = ucr.company_id AND c.organization_id = ?
                        WHERE ucr.user_id = ?
                        UNION ALL
                        SELECT usr.id, 'STORE', s.company_id, s.id, s.name || ' (' || s.code || ')', r.id, r.code, r.name,
                               r.is_system, r.status, 2
                        FROM user_store_roles usr JOIN roles r ON r.id = usr.role_id
                        JOIN stores s ON s.id = usr.store_id AND s.organization_id = ?
                        WHERE usr.user_id = ?
                        ORDER BY ord, scope_name, name""",
                (rs, i) -> new Assignment(rs.getObject("id", UUID.class), ScopeType.valueOf(rs.getString("scope_type")),
                        rs.getObject("company_id", UUID.class), rs.getObject("store_id", UUID.class),
                        rs.getString("scope_name"), rs.getObject("role_id", UUID.class), rs.getString("code"),
                        rs.getString("name"), rs.getBoolean("is_system"), rs.getString("status")),
                orgId, userId, orgId, userId, orgId, userId);
    }

    public Optional<Assignment> findAssignment(UUID orgId, UUID userId, ScopeType scopeType, UUID assignmentId) {
        return assignments(orgId, userId).stream()
                .filter(a -> a.scopeType() == scopeType && a.id().equals(assignmentId))
                .findFirst();
    }

    /**
     * Deletes one assignment. When it was the user's last role at that company/store, the
     * company/store membership is marked REMOVED.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void revoke(Assignment assignment, UUID userId, UUID actorId) {
        switch (assignment.scopeType()) {
            case ORGANIZATION -> jdbc.update("DELETE FROM user_roles WHERE id = ?", assignment.id());
            case COMPANY -> {
                jdbc.update("DELETE FROM user_company_roles WHERE id = ?", assignment.id());
                jdbc.update("""
                        UPDATE company_members SET status = 'REMOVED', updated_at = now(), updated_by = ?
                        WHERE company_id = ? AND user_id = ?
                          AND NOT EXISTS (SELECT 1 FROM user_company_roles WHERE company_id = ? AND user_id = ?)""",
                        actorId, assignment.companyId(), userId, assignment.companyId(), userId);
            }
            case STORE -> {
                jdbc.update("DELETE FROM user_store_roles WHERE id = ?", assignment.id());
                jdbc.update("""
                        UPDATE store_members SET status = 'REMOVED', updated_at = now(), updated_by = ?
                        WHERE store_id = ? AND user_id = ?
                          AND NOT EXISTS (SELECT 1 FROM user_store_roles WHERE store_id = ? AND user_id = ?)""",
                        actorId, assignment.storeId(), userId, assignment.storeId(), userId);
            }
        }
    }

    /** Removes every role and company/store membership of the user inside the organization. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeAllInOrganization(UUID orgId, UUID userId, UUID actorId) {
        jdbc.update("DELETE FROM user_roles WHERE organization_id = ? AND user_id = ?", orgId, userId);
        jdbc.update("""
                DELETE FROM user_company_roles WHERE user_id = ?
                  AND company_id IN (SELECT id FROM companies WHERE organization_id = ?)""", userId, orgId);
        jdbc.update("""
                DELETE FROM user_store_roles WHERE user_id = ?
                  AND store_id IN (SELECT id FROM stores WHERE organization_id = ?)""", userId, orgId);
        jdbc.update("""
                UPDATE company_members SET status = 'REMOVED', updated_at = now(), updated_by = ?
                WHERE user_id = ? AND company_id IN (SELECT id FROM companies WHERE organization_id = ?)""",
                actorId, userId, orgId);
        jdbc.update("""
                UPDATE store_members SET status = 'REMOVED', updated_at = now(), updated_by = ?
                WHERE user_id = ? AND store_id IN (SELECT id FROM stores WHERE organization_id = ?)""",
                actorId, userId, orgId);
    }

    private Role requireSystemRole(String code) {
        return roleRepository.findSystemRole(code)
                .orElseThrow(() -> BusinessException.badRequest("UNKNOWN_ROLE", "Unknown role " + code));
    }
}
