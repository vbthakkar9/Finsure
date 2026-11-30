package com.finsure.pharmacy.catalog.repository;

import com.finsure.pharmacy.catalog.entity.ProductCategory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductCategoryRepository extends JpaRepository<ProductCategory, UUID> {

    Optional<ProductCategory> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<ProductCategory> findByOrganizationIdOrderByName(UUID organizationId);

    @Query("select count(c) > 0 from ProductCategory c where c.organizationId = :orgId and lower(c.name) = lower(:name) and ((:parentId is null and c.parentId is null) or c.parentId = :parentId) and (:excludeId is null or c.id <> :excludeId)")
    boolean nameExists(@Param("orgId") UUID organizationId, @Param("parentId") UUID parentId, @Param("name") String name, @Param("excludeId") UUID excludeId);

    boolean existsByParentId(UUID parentId);
}
