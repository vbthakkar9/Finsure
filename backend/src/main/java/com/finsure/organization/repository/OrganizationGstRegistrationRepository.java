package com.finsure.organization.repository;

import com.finsure.organization.entity.OrganizationGstRegistration;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrganizationGstRegistrationRepository extends JpaRepository<OrganizationGstRegistration, UUID> {

    List<OrganizationGstRegistration> findByOrganizationIdOrderByStateCodeAscGstinAsc(UUID organizationId);

    Optional<OrganizationGstRegistration> findByIdAndOrganizationId(UUID id, UUID organizationId);

    boolean existsByGstin(String gstin);

    boolean existsByOrganizationIdAndStateCodeAndStatus(UUID organizationId, String stateCode, String status);

    boolean existsByOrganizationIdAndPrimaryTrue(UUID organizationId);
}
