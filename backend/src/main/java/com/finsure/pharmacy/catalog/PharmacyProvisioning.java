package com.finsure.pharmacy.catalog;

import com.finsure.organization.OrganizationCreatedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Gives every new organization its default units and GST tax categories, inside the transaction
 * that creates the organization. The defaults live in one place: the database function
 * {@code provision_pharmacy_master_data} (V8), which also provisioned existing organizations.
 */
@Component
@RequiredArgsConstructor
public class PharmacyProvisioning {

    private final JdbcTemplate jdbc;

    @EventListener
    public void onOrganizationCreated(OrganizationCreatedEvent event) {
        jdbc.queryForObject("SELECT provision_pharmacy_master_data(?, ?)::text", String.class,
                event.tenantId(), event.organizationId());
    }
}
