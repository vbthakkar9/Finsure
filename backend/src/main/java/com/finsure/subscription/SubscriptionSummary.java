package com.finsure.subscription;

import java.time.Instant;

public record SubscriptionSummary(String planCode, String planName, String status, Instant startsAt, Instant endsAt,
                                  SubscriptionLimits limits, long organizationsUsed, long companiesUsed,
                                  long storesUsed, long usersUsed) {
}
