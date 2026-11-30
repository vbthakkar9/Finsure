package com.finsure.pharmacy.product.repository;

import com.finsure.pharmacy.product.entity.ProductBarcode;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductBarcodeRepository extends JpaRepository<ProductBarcode, UUID> {

    List<ProductBarcode> findByProductIdOrderByCreatedAt(UUID productId);

    Optional<ProductBarcode> findByOrganizationIdAndBarcode(UUID organizationId, String barcode);

    Optional<ProductBarcode> findByIdAndProductId(UUID id, UUID productId);
}
