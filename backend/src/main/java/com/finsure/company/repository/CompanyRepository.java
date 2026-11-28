package com.finsure.company.repository;

import com.finsure.company.entity.Company;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CompanyRepository extends JpaRepository<Company, UUID> {

    Optional<Company> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<Company> findByOrganizationIdOrderByName(UUID organizationId);

    @Query("select count(c) > 0 from Company c where c.organizationId = :orgId and lower(c.name) = lower(:name)")
    boolean existsByOrganizationIdAndNameIgnoreCase(@Param("orgId") UUID organizationId, @Param("name") String name);
}
