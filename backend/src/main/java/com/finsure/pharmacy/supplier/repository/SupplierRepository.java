package com.finsure.pharmacy.supplier.repository;

import com.finsure.pharmacy.supplier.entity.Supplier;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface SupplierRepository extends JpaRepository<Supplier, UUID> {

    Optional<Supplier> findByIdAndOrganizationId(UUID id, UUID organizationId);

    boolean existsByOrganizationIdAndCode(UUID organizationId, String code);

    Optional<Supplier> findFirstByOrganizationIdAndGstin(UUID organizationId, String gstin);

    Optional<Supplier> findFirstByOrganizationIdAndMobile(UUID organizationId, String mobile);
}
