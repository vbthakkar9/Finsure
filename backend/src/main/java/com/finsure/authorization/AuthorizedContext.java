package com.finsure.authorization;

import java.util.UUID;

/**
 * Business context that has been validated against the database for the current user.
 * Services must take tenant/organization/store ids for data access from here, never from
 * request bodies or headers directly.
 *
 * @param storeId null for the organization level ("All stores"), else the selected store
 */
public record AuthorizedContext(UUID userId, UUID tenantId, UUID organizationId, UUID storeId) {

    public ScopeType level() {
        return storeId != null ? ScopeType.STORE : ScopeType.ORGANIZATION;
    }

    /** The organization-level context of the same user and organization. */
    public AuthorizedContext organizationLevel() {
        return new AuthorizedContext(userId, tenantId, organizationId, null);
    }
}
