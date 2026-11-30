package com.finsure.organization;

import java.util.UUID;

/**
 * Published synchronously inside the transaction that creates an organization, so modules can
 * provision their own reference data (e.g. pharmacy units and tax categories) without the
 * organization code depending on them. A failing listener rolls the creation back.
 */
public record OrganizationCreatedEvent(UUID tenantId, UUID organizationId) {
}
