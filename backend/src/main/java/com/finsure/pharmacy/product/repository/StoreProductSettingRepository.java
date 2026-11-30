package com.finsure.pharmacy.product.repository;

import com.finsure.pharmacy.product.entity.StoreProductSetting;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StoreProductSettingRepository extends JpaRepository<StoreProductSetting, UUID> {

    Optional<StoreProductSetting> findByStoreIdAndProductId(UUID storeId, UUID productId);

    List<StoreProductSetting> findByProductId(UUID productId);
}
