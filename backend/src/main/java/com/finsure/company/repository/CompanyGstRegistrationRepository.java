package com.finsure.company.repository;

import com.finsure.company.entity.CompanyGstRegistration;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CompanyGstRegistrationRepository extends JpaRepository<CompanyGstRegistration, UUID> {

    List<CompanyGstRegistration> findByCompanyIdOrderByGstin(UUID companyId);

    Optional<CompanyGstRegistration> findByIdAndCompanyId(UUID id, UUID companyId);

    boolean existsByTenantIdAndGstin(UUID tenantId, String gstin);

    boolean existsByCompanyIdAndPrimaryTrue(UUID companyId);
}
