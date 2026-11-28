package com.finsure.audit;

import lombok.Builder;

import java.util.Map;
import java.util.UUID;

/**
 * An audit trail entry. Before/after/details are serialized to JSONB.
 */
@Builder
public record AuditEvent(
        UUID tenantId,
        UUID organizationId,
        UUID companyId,
        UUID storeId,
        UUID actorUserId,
        AuditCategory category,
        String action,
        String entityType,
        UUID entityId,
        AuditOutcome outcome,
        Object before,
        Object after,
        Map<String, Object> details) {
}
