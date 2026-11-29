package com.finsure.subscription;

/** Effective limits of a tenant's subscription period. Null = unlimited. */
public record SubscriptionLimits(Integer maxStores, Integer maxUsers, Integer storageLimitMb) {
}
