package com.finsure.organization.repository;

import com.finsure.organization.entity.OrganizationModule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OrganizationModuleRepository extends JpaRepository<OrganizationModule, UUID> {

    List<OrganizationModule> findByOrganizationIdOrderByModuleCode(UUID organizationId);
}
