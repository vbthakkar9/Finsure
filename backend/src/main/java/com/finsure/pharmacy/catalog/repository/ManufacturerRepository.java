package com.finsure.pharmacy.catalog.repository;

import com.finsure.pharmacy.catalog.entity.Manufacturer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ManufacturerRepository extends JpaRepository<Manufacturer, UUID> {

    Optional<Manufacturer> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<Manufacturer> findByOrganizationIdOrderByName(UUID organizationId);

    @Query("select count(m) > 0 from Manufacturer m where m.organizationId = :orgId and lower(m.name) = lower(:name) and (:excludeId is null or m.id <> :excludeId)")
    boolean nameExists(@Param("orgId") UUID organizationId, @Param("name") String name, @Param("excludeId") UUID excludeId);
}
