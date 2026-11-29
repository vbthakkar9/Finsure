package com.finsure.authorization;

import com.finsure.subscription.SubscriptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Database queries behind {@link CommonAuthorizationService}. Every method hits the database.
 * There is deliberately no caching layer, so changes to roles, memberships or status
 * take effect on the very next request.
 */
@Repository
@RequiredArgsConstructor
public class AuthorizationRepository {

    /**
     * Roles effective for (user, organization, store?): organization roles plus, for a selected
     * store, the roles on that store, provided the user is an ACTIVE member of an ACTIVE
     * organization in an ACTIVE tenant and the store membership is ACTIVE.
     */
    private static final String EFFECTIVE_ROLES_CTE = """
            WITH member AS (
                SELECT om.organization_id
                FROM organization_members om
                JOIN organizations o ON o.id = om.organization_id AND o.status = 'ACTIVE'
                JOIN tenants t ON t.id = o.tenant_id AND t.status = 'ACTIVE'
                WHERE om.user_id = :userId AND om.organization_id = :orgId AND om.status = 'ACTIVE'
            ),
            effective_roles AS (
                SELECT ur.role_id
                FROM user_roles ur
                JOIN member m ON m.organization_id = ur.organization_id
                WHERE ur.user_id = :userId
                UNION
                SELECT usr.role_id
                FROM user_store_roles usr
                JOIN store_members sm ON sm.store_id = usr.store_id AND sm.user_id = usr.user_id AND sm.status = 'ACTIVE'
                JOIN stores s ON s.id = usr.store_id AND s.status = 'ACTIVE' AND s.organization_id = :orgId
                WHERE usr.user_id = :userId AND usr.store_id = :storeId AND EXISTS (SELECT 1 FROM member)
            ),
            active_roles AS (
                SELECT r.id
                FROM effective_roles er
                JOIN roles r ON r.id = er.role_id AND r.status = 'ACTIVE'
            )
            """;

    /**
     * Permissions of active roles, restricted to modules enabled for the organization. Without a
     * subscription period in force (ended or cancelled), only read-only permissions remain.
     */
    private static final String EFFECTIVE_PERMISSIONS = EFFECTIVE_ROLES_CTE + """
            SELECT DISTINCT p.code
            FROM active_roles ar
            JOIN role_permissions rp ON rp.role_id = ar.id
            JOIN permissions p ON p.id = rp.permission_id
            JOIN module_definitions md ON md.code = p.module_code
            WHERE (md.is_core OR EXISTS (
                SELECT 1 FROM organization_modules omod
                WHERE omod.organization_id = :orgId AND omod.module_code = p.module_code AND omod.enabled))
              AND (p.is_read_only OR EXISTS (
                SELECT 1 FROM organizations sub_o JOIN tenant_subscriptions ts ON ts.tenant_id = sub_o.tenant_id
                WHERE sub_o.id = :orgId AND""" + SubscriptionService.CURRENT_PERIOD_CONDITION + "))\n";

    private final NamedParameterJdbcTemplate jdbc;

    /** True when the permission exists and stays effective without an active subscription. */
    public boolean isReadOnlyPermission(String permissionCode) {
        Boolean result = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM permissions WHERE code = :code AND is_read_only)",
                new MapSqlParameterSource("code", permissionCode), Boolean.class);
        return Boolean.TRUE.equals(result);
    }

    public boolean hasPermission(UUID userId, UUID orgId, UUID storeId, String permissionCode) {
        String sql = "SELECT EXISTS (" + EFFECTIVE_PERMISSIONS + " AND p.code = :permission)";
        Boolean result = jdbc.queryForObject(sql, params(userId, orgId, storeId)
                .addValue("permission", permissionCode), Boolean.class);
        return Boolean.TRUE.equals(result);
    }

    public Set<String> effectivePermissions(UUID userId, UUID orgId, UUID storeId) {
        return new HashSet<>(jdbc.queryForList(EFFECTIVE_PERMISSIONS, params(userId, orgId, storeId), String.class));
    }

    /** True if the user holds at least one active role that applies at the given level. */
    public boolean hasAnyEffectiveRole(UUID userId, UUID orgId, UUID storeId) {
        String sql = EFFECTIVE_ROLES_CTE + " SELECT EXISTS (SELECT 1 FROM active_roles)";
        Boolean result = jdbc.queryForObject(sql, params(userId, orgId, storeId), Boolean.class);
        return Boolean.TRUE.equals(result);
    }

    /** Returns the tenant id if the user is an active member of the active organization. */
    public Optional<UUID> findMembershipTenant(UUID userId, UUID orgId) {
        List<UUID> rows = jdbc.queryForList("""
                SELECT o.tenant_id
                FROM organization_members om
                JOIN organizations o ON o.id = om.organization_id AND o.status = 'ACTIVE'
                JOIN tenants t ON t.id = o.tenant_id AND t.status = 'ACTIVE'
                WHERE om.user_id = :userId AND om.organization_id = :orgId AND om.status = 'ACTIVE'
                """, new MapSqlParameterSource().addValue("userId", userId).addValue("orgId", orgId), UUID.class);
        return rows.stream().findFirst();
    }

    public List<UUID> activeOrganizationIds(UUID userId) {
        return jdbc.queryForList("""
                SELECT om.organization_id
                FROM organization_members om
                JOIN organizations o ON o.id = om.organization_id AND o.status = 'ACTIVE'
                JOIN tenants t ON t.id = o.tenant_id AND t.status = 'ACTIVE'
                WHERE om.user_id = :userId AND om.status = 'ACTIVE'
                ORDER BY om.created_at
                """, new MapSqlParameterSource("userId", userId), UUID.class);
    }

    public Optional<StoreRef> findStore(UUID storeId) {
        return jdbc.query("SELECT id, organization_id, tenant_id FROM stores WHERE id = :id",
                new MapSqlParameterSource("id", storeId),
                (rs, i) -> new StoreRef(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                        rs.getObject("tenant_id", UUID.class)))
                .stream().findFirst();
    }

    /** True when the user holds an active organization-level role (access to every store). */
    public boolean hasOrganizationRole(UUID userId, UUID orgId) {
        Boolean result = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id = ur.role_id AND r.status = 'ACTIVE'
                               WHERE ur.user_id = :userId AND ur.organization_id = :orgId)""",
                new MapSqlParameterSource().addValue("userId", userId).addValue("orgId", orgId), Boolean.class);
        return Boolean.TRUE.equals(result);
    }

    /**
     * Stores of the organization the user can access: all of them with an organization role,
     * otherwise the stores with an active store role. The caller must have validated membership.
     */
    public List<UUID> accessibleStoreIds(UUID userId, UUID orgId) {
        return jdbc.queryForList("""
                SELECT s.id FROM stores s
                WHERE s.organization_id = :orgId AND (
                    EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id = ur.role_id AND r.status = 'ACTIVE'
                            WHERE ur.user_id = :userId AND ur.organization_id = :orgId)
                    OR EXISTS (SELECT 1 FROM user_store_roles usr
                            JOIN store_members sm ON sm.store_id = usr.store_id AND sm.user_id = usr.user_id AND sm.status = 'ACTIVE'
                            JOIN roles r ON r.id = usr.role_id AND r.status = 'ACTIVE'
                            WHERE usr.user_id = :userId AND usr.store_id = s.id))
                """, new MapSqlParameterSource().addValue("userId", userId).addValue("orgId", orgId), UUID.class);
    }

    public boolean isActivePlatformAdmin(UUID userId) {
        Boolean result = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM users WHERE id = :id AND is_platform_admin AND status = 'ACTIVE')",
                new MapSqlParameterSource("id", userId), Boolean.class);
        return Boolean.TRUE.equals(result);
    }

    private static MapSqlParameterSource params(UUID userId, UUID orgId, UUID storeId) {
        return new MapSqlParameterSource()
                .addValue("userId", userId, Types.OTHER)
                .addValue("orgId", orgId, Types.OTHER)
                .addValue("storeId", storeId, Types.OTHER);
    }

    public record StoreRef(UUID id, UUID organizationId, UUID tenantId) {
    }
}
