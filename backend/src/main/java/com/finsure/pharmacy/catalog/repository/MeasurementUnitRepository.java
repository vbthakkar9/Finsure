package com.finsure.pharmacy.catalog.repository;

import com.finsure.pharmacy.catalog.entity.MeasurementUnit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MeasurementUnitRepository extends JpaRepository<MeasurementUnit, UUID> {

    Optional<MeasurementUnit> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<MeasurementUnit> findByOrganizationIdOrderByName(UUID organizationId);

    boolean existsByOrganizationIdAndCode(UUID organizationId, String code);
}
