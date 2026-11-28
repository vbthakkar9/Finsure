package com.finsure.authorization;

import java.util.UUID;

/**
 * Business context that has been validated against the database for the current user.
 * Services must take tenant/organization/company/store ids for data access from here,
 * never from request bodies or headers directly.
 *
 * @param companyId null for organization-level context ("All stores")
 * @param storeId   null unless a single store is selected
 */
public record AuthorizedContext(UUID userId, UUID tenantId, UUID organizationId, UUID companyId, UUID storeId) {

    public ScopeType level() {
        if (storeId != null) {
            return ScopeType.STORE;
        }
        return companyId != null ? ScopeType.COMPANY : ScopeType.ORGANIZATION;
    }
}
