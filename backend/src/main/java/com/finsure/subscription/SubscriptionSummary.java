package com.finsure.subscription;

import java.time.Instant;

/**
 * Plan and usage of a tenant. For an ended subscription the last period is described,
 * {@code state} is ENDED and {@code readOnly} is true. Without any period, plan fields are null.
 */
public record SubscriptionSummary(String planCode, String planName, String status, Instant startsAt, Instant endsAt,
                                  SubscriptionLimits limits, long organizationsUsed, long companiesUsed,
                                  long storesUsed, long usersUsed, SubscriptionState state, boolean readOnly) {
}
