package com.finsure.pharmacy.catalog.repository;

import com.finsure.pharmacy.catalog.entity.TaxCategory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TaxCategoryRepository extends JpaRepository<TaxCategory, UUID> {

    Optional<TaxCategory> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<TaxCategory> findByOrganizationIdOrderByName(UUID organizationId);

    boolean existsByOrganizationIdAndCode(UUID organizationId, String code);
}
