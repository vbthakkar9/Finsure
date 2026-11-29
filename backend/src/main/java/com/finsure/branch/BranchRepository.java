package com.finsure.branch;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface BranchRepository extends JpaRepository<Branch, UUID> {

    List<Branch> findByStoreIdOrderByName(UUID storeId);

    @Query("select count(b) > 0 from Branch b where b.storeId = :storeId and lower(b.code) = lower(:code)")
    boolean existsByStoreIdAndCodeIgnoreCase(@Param("storeId") UUID storeId, @Param("code") String code);

    java.util.Optional<Branch> findByIdAndStoreId(UUID id, UUID storeId);

    @Query("select count(b) > 0 from Branch b where b.storeId = :storeId and lower(b.code) = lower(:code) and b.id <> :excludeId")
    boolean existsOtherWithCode(@Param("storeId") UUID storeId, @Param("code") String code, @Param("excludeId") UUID excludeId);
}
