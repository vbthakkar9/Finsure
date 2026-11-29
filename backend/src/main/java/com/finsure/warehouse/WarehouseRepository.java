package com.finsure.warehouse;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WarehouseRepository extends JpaRepository<Warehouse, UUID> {

    List<Warehouse> findByStoreIdOrderByName(UUID storeId);

    boolean existsByStoreIdAndDefaultWarehouseTrue(UUID storeId);

    Optional<Warehouse> findByIdAndStoreId(UUID id, UUID storeId);

    Optional<Warehouse> findByStoreIdAndDefaultWarehouseTrue(UUID storeId);

    @Query("select count(w) > 0 from Warehouse w where w.storeId = :storeId and lower(w.code) = lower(:code) and w.id <> :excludeId")
    boolean existsOtherWithCode(@Param("storeId") UUID storeId, @Param("code") String code, @Param("excludeId") UUID excludeId);
}
