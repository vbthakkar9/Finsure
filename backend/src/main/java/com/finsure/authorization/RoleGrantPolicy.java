package com.finsure.authorization;

import com.finsure.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Rules for granting the built-in roles, in one place.
 *
 * <ul>
 *   <li><b>No escalation</b>: an actor can only grant (or revoke) permissions they currently hold
 *       at the target scope. Only holders of the OWNER role may grant or revoke OWNER.</li>
 *   <li><b>Protected members</b>: nobody manages their own memberships or roles, the organization
 *       owner cannot be managed by others, and a member whose organization permissions exceed the
 *       actor's cannot be managed by that actor.</li>
 * </ul>
 * All checks read the database. Nothing is cached.
 */
@Component
@RequiredArgsConstructor
public class RoleGrantPolicy {

    public static final String OWNER_ROLE = "OWNER";

    private final CommonAuthorizationService authorizationService;
    private final NamedParameterJdbcTemplate jdbc;

    /** Throws 403 PRIVILEGE_ESCALATION unless the actor holds every permission in the given context. */
    public void assertActorHolds(AuthorizedContext actorContext, Collection<String> permissionCodes) {
        if (permissionCodes.isEmpty()) {
            return;
        }
        Set<String> missing = new TreeSet<>(permissionCodes);
        missing.removeAll(authorizationService.effectivePermissions(actorContext));
        if (!missing.isEmpty()) {
            throw escalation("You cannot grant permissions you do not hold: " + String.join(", ", missing));
        }
    }

    /**
     * The actor may grant or revoke the role at the scope of {@code actorContext}: they hold all of
     * its permissions there, and OWNER is only handled by OWNER holders.
     */
    public void assertCanGrantRole(AuthorizedContext actorContext, UUID roleId, String roleCode) {
        if (OWNER_ROLE.equals(roleCode) && !holdsOwnerRole(actorContext.userId(), actorContext.organizationId())) {
            throw escalation("Only an owner can grant or revoke the Owner role");
        }
        assertActorHolds(actorContext, rolePermissionCodes(roleId));
    }

    /** The actor may change the target member's status or role assignments. */
    public void assertCanManageMember(AuthorizedContext orgContext, UUID targetUserId) {
        if (orgContext.userId().equals(targetUserId)) {
            throw BusinessException.badRequest("SELF_MANAGEMENT", "You cannot change your own membership or roles");
        }
        Boolean owner = jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM organization_members
                                       WHERE organization_id = :orgId AND user_id = :userId AND is_owner)""",
                new MapSqlParameterSource().addValue("orgId", orgContext.organizationId()).addValue("userId", targetUserId),
                Boolean.class);
        if (Boolean.TRUE.equals(owner)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "OWNER_PROTECTED", "The organization owner cannot be changed by other members");
        }
        if (holdsOwnerRole(targetUserId, orgContext.organizationId())
                && !holdsOwnerRole(orgContext.userId(), orgContext.organizationId())) {
            throw escalation("Only an owner can manage another owner");
        }
        Set<String> targetPermissions = organizationRolePermissions(targetUserId, orgContext.organizationId());
        targetPermissions.removeAll(authorizationService.effectivePermissions(orgContext));
        if (!targetPermissions.isEmpty()) {
            throw escalation("This member has permissions you do not hold, so you cannot manage them");
        }
    }

    public Set<String> rolePermissionCodes(UUID roleId) {
        return new HashSet<>(jdbc.queryForList("""
                        SELECT p.code FROM role_permissions rp JOIN permissions p ON p.id = rp.permission_id
                        WHERE rp.role_id = :roleId""",
                new MapSqlParameterSource("roleId", roleId), String.class));
    }

    public boolean holdsOwnerRole(UUID userId, UUID organizationId) {
        Boolean result = jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id = ur.role_id
                                       WHERE ur.user_id = :userId AND ur.organization_id = :orgId
                                         AND r.code = 'OWNER' AND r.status = 'ACTIVE')""",
                new MapSqlParameterSource().addValue("userId", userId).addValue("orgId", organizationId), Boolean.class);
        return Boolean.TRUE.equals(result);
    }

    /** Permissions from the user's active organization-level roles, regardless of membership status. */
    private Set<String> organizationRolePermissions(UUID userId, UUID organizationId) {
        List<String> codes = jdbc.queryForList("""
                        SELECT DISTINCT p.code
                        FROM user_roles ur
                        JOIN roles r ON r.id = ur.role_id AND r.status = 'ACTIVE'
                        JOIN role_permissions rp ON rp.role_id = r.id
                        JOIN permissions p ON p.id = rp.permission_id
                        WHERE ur.user_id = :userId AND ur.organization_id = :orgId""",
                new MapSqlParameterSource().addValue("userId", userId).addValue("orgId", organizationId), String.class);
        return new HashSet<>(codes);
    }

    private static BusinessException escalation(String message) {
        return new BusinessException(HttpStatus.FORBIDDEN, "PRIVILEGE_ESCALATION", message);
    }
}
