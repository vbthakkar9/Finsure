package com.finsure.subscription;

/** Effective limits of a tenant's current subscription. Null = unlimited. */
public record SubscriptionLimits(Integer maxOrganizations, Integer maxCompanies, Integer maxStores,
                                 Integer maxUsers, Integer storageLimitMb) {
}
