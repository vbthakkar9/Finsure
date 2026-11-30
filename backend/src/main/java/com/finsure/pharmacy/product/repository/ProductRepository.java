package com.finsure.pharmacy.product.repository;

import com.finsure.pharmacy.product.entity.Product;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;

public interface ProductRepository extends JpaRepository<Product, UUID> {

    Optional<Product> findByIdAndOrganizationId(UUID id, UUID organizationId);

    /** Locks the product row, so store price changes and MRP changes are serialized. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Product p where p.id = :id and p.organizationId = :orgId")
    Optional<Product> lockByIdAndOrganizationId(@Param("id") UUID id, @Param("orgId") UUID organizationId);

    boolean existsByOrganizationIdAndCode(UUID organizationId, String code);
}
