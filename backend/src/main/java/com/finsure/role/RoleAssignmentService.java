package com.finsure.role;

import com.finsure.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Creates memberships and scoped role assignments. Callers are responsible for authorizing
 * the operation. This service only enforces structural rules (role scope and ownership).
 */
@Service
@RequiredArgsConstructor
public class RoleAssignmentService {

    private final RoleRepository roleRepository;
    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public void addOrganizationMember(UUID tenantId, UUID orgId, UUID userId, boolean owner, UUID actorId) {
        jdbc.update("""
                        INSERT INTO organization_members (tenant_id, organization_id, user_id, status, is_owner, joined_at, created_by, updated_by)
                        VALUES (?, ?, ?, 'ACTIVE', ?, now(), ?, ?)
                        ON CONFLICT (organization_id, user_id) DO UPDATE SET status = 'ACTIVE', updated_at = now()""",
                tenantId, orgId, userId, owner, actorId, actorId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void assignOrganizationRole(UUID tenantId, UUID orgId, UUID userId, String roleCode, UUID actorId) {
        Role role = requireRole(roleCode, "ORGANIZATION", orgId);
        jdbc.update("""
                        INSERT INTO user_roles (tenant_id, organization_id, user_id, role_id, created_by)
                        VALUES (?, ?, ?, ?, ?) ON CONFLICT (organization_id, user_id, role_id) DO NOTHING""",
                tenantId, orgId, userId, role.getId(), actorId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void assignCompanyRole(UUID tenantId, UUID orgId, UUID companyId, UUID userId, String roleCode, UUID actorId) {
        Role role = requireRole(roleCode, "COMPANY", orgId);
        jdbc.update("""
                        INSERT INTO company_members (tenant_id, company_id, user_id, status, created_by, updated_by)
                        VALUES (?, ?, ?, 'ACTIVE', ?, ?)
                        ON CONFLICT (company_id, user_id) DO UPDATE SET status = 'ACTIVE', updated_at = now()""",
                tenantId, companyId, userId, actorId, actorId);
        jdbc.update("""
                        INSERT INTO user_company_roles (tenant_id, company_id, user_id, role_id, created_by)
                        VALUES (?, ?, ?, ?, ?) ON CONFLICT (company_id, user_id, role_id) DO NOTHING""",
                tenantId, companyId, userId, role.getId(), actorId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void assignStoreRole(UUID tenantId, UUID orgId, UUID storeId, UUID userId, String roleCode, UUID actorId) {
        Role role = requireRole(roleCode, "STORE", orgId);
        jdbc.update("""
                        INSERT INTO store_members (tenant_id, store_id, user_id, status, created_by, updated_by)
                        VALUES (?, ?, ?, 'ACTIVE', ?, ?)
                        ON CONFLICT (store_id, user_id) DO UPDATE SET status = 'ACTIVE', updated_at = now()""",
                tenantId, storeId, userId, actorId, actorId);
        jdbc.update("""
                        INSERT INTO user_store_roles (tenant_id, store_id, user_id, role_id, created_by)
                        VALUES (?, ?, ?, ?, ?) ON CONFLICT (store_id, user_id, role_id) DO NOTHING""",
                tenantId, storeId, userId, role.getId(), actorId);
    }

    private Role requireRole(String code, String scope, UUID orgId) {
        Role role = roleRepository.findSystemRole(code)
                .orElseThrow(() -> BusinessException.badRequest("UNKNOWN_ROLE", "Unknown role " + code));
        if (!scope.equals(role.getScopeLevel())) {
            throw BusinessException.badRequest("ROLE_SCOPE_MISMATCH", "Role " + code + " cannot be assigned at " + scope + " level");
        }
        if (!role.isSystem() && !orgId.equals(role.getOrganizationId())) {
            throw BusinessException.badRequest("UNKNOWN_ROLE", "Unknown role " + code);
        }
        return role;
    }
}
