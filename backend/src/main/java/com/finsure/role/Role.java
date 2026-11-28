package com.finsure.role;

import com.finsure.common.entity.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/**
 * A role groups permissions. System roles (tenant/organization null) are shared templates.
 * Custom roles belong to one organization.
 */
@Getter
@Setter
@Entity
@Table(name = "roles")
public class Role extends AuditableEntity {

    @Column(name = "tenant_id", updatable = false)
    private UUID tenantId;

    @Column(name = "organization_id", updatable = false)
    private UUID organizationId;

    @Column(name = "code", nullable = false, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "scope_level", nullable = false, length = 20)
    private String scopeLevel;

    @Column(name = "is_system", nullable = false, updatable = false)
    private boolean system;

    @Column(name = "status", nullable = false, length = 20)
    private String status = "ACTIVE";
}
