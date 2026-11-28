package com.finsure.store.repository;

import com.finsure.store.entity.Store;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StoreRepository extends JpaRepository<Store, UUID> {

    Optional<Store> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<Store> findByOrganizationIdOrderByName(UUID organizationId);

    @Query("select count(s) > 0 from Store s where s.organizationId = :orgId and lower(s.code) = lower(:code)")
    boolean existsByOrganizationIdAndCodeIgnoreCase(@Param("orgId") UUID organizationId, @Param("code") String code);
}
