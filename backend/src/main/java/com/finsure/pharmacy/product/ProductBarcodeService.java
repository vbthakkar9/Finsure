package com.finsure.pharmacy.product;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.exception.BusinessException;
import com.finsure.common.validation.Barcodes;
import com.finsure.configuration.sequence.NumberSequenceService;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.product.dto.ProductDtos.BarcodeDto;
import com.finsure.pharmacy.product.entity.Product;
import com.finsure.pharmacy.product.entity.ProductBarcode;
import com.finsure.pharmacy.product.repository.ProductBarcodeRepository;
import com.finsure.pharmacy.product.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Barcodes of catalogue products. A barcode identifies one product within the organization;
 * EAN/UPC codes must carry a valid check digit. The first barcode of a product is its primary
 * barcode (printed on labels and shown in lists).
 */
@Service
@RequiredArgsConstructor
public class ProductBarcodeService {

    private final ProductRepository productRepository;
    private final ProductBarcodeRepository barcodeRepository;
    private final NumberSequenceService sequenceService;
    private final MasterDataSupport support;
    private final AuditService auditService;

    @Transactional
    public List<BarcodeDto> add(UUID productId, String barcode) {
        AuthorizedContext ctx = support.context(ProductService.MANAGE);
        Product product = lockProduct(ctx, productId);
        addInternal(ctx, product, barcode, "barcode");
        return list(productId);
    }

    /** Generates an in-store EAN-13 (GS1 prefix 2) from the organization's barcode sequence. */
    @Transactional
    public List<BarcodeDto> generate(UUID productId) {
        AuthorizedContext ctx = support.context(ProductService.MANAGE);
        Product product = lockProduct(ctx, productId);
        String code;
        do {
            long number = Long.parseLong(sequenceService.next(ctx.tenantId(), "BARCODE", "ORGANIZATION",
                    ctx.organizationId(), "ALL", "", 1));
            code = Barcodes.internalEan13(number);
        } while (barcodeRepository.findByOrganizationIdAndBarcode(ctx.organizationId(), code).isPresent());
        save(ctx, product, code, "INTERNAL");
        return list(productId);
    }

    @Transactional
    public List<BarcodeDto> makePrimary(UUID productId, UUID barcodeId) {
        AuthorizedContext ctx = support.context(ProductService.MANAGE);
        Product product = lockProduct(ctx, productId);
        ProductBarcode target = barcodeRepository.findByIdAndProductId(barcodeId, productId)
                .orElseThrow(() -> BusinessException.notFound("Barcode"));
        if (!target.isPrimary()) {
            barcodeRepository.findByProductIdOrderByCreatedAt(productId).stream().filter(ProductBarcode::isPrimary)
                    .forEach(b -> {
                        b.setPrimary(false);
                        barcodeRepository.saveAndFlush(b);
                    });
            target.setPrimary(true);
            barcodeRepository.saveAndFlush(target);
            audit(ctx, product, "PRODUCT_BARCODE_PRIMARY", target.getBarcode());
        }
        return list(productId);
    }

    /** Removes a barcode; when it was primary, the oldest remaining barcode becomes primary. */
    @Transactional
    public List<BarcodeDto> remove(UUID productId, UUID barcodeId) {
        AuthorizedContext ctx = support.context(ProductService.MANAGE);
        Product product = lockProduct(ctx, productId);
        ProductBarcode target = barcodeRepository.findByIdAndProductId(barcodeId, productId)
                .orElseThrow(() -> BusinessException.notFound("Barcode"));
        barcodeRepository.delete(target);
        barcodeRepository.flush();
        if (target.isPrimary()) {
            barcodeRepository.findByProductIdOrderByCreatedAt(productId).stream().findFirst().ifPresent(b -> {
                b.setPrimary(true);
                barcodeRepository.saveAndFlush(b);
            });
        }
        audit(ctx, product, "PRODUCT_BARCODE_REMOVED", target.getBarcode());
        return list(productId);
    }

    /** Validates and adds a barcode to a product in the caller's transaction (also used on create). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void addInternal(AuthorizedContext ctx, Product product, String rawBarcode, String field) {
        String barcode = Barcodes.normalize(rawBarcode);
        if (!Barcodes.isValid(barcode)) {
            throw BusinessException.badRequest("INVALID_BARCODE", field,
                    "Invalid barcode: use 4-64 letters, digits or '-'; EAN/UPC codes need a valid check digit");
        }
        save(ctx, product, barcode, Barcodes.typeOf(barcode));
    }

    private void save(AuthorizedContext ctx, Product product, String barcode, String type) {
        barcodeRepository.findByOrganizationIdAndBarcode(ctx.organizationId(), barcode).ifPresent(existing -> {
            String owner = productRepository.findById(existing.getProductId())
                    .map(p -> p.getName() + " (" + p.getCode() + ")").orElse("another product");
            throw BusinessException.conflict("DUPLICATE_BARCODE", "barcode",
                    "Barcode " + barcode + " is already assigned to " + owner);
        });
        ProductBarcode entity = new ProductBarcode();
        entity.setTenantId(ctx.tenantId());
        entity.setOrganizationId(ctx.organizationId());
        entity.setProductId(product.getId());
        entity.setBarcode(barcode);
        entity.setBarcodeType(type);
        entity.setPrimary(barcodeRepository.findByProductIdOrderByCreatedAt(product.getId()).isEmpty());
        barcodeRepository.saveAndFlush(entity);
        audit(ctx, product, "PRODUCT_BARCODE_ADDED", barcode);
    }

    private Product lockProduct(AuthorizedContext ctx, UUID productId) {
        return productRepository.lockByIdAndOrganizationId(productId, ctx.organizationId())
                .orElseThrow(() -> BusinessException.notFound("Product"));
    }

    private List<BarcodeDto> list(UUID productId) {
        return barcodeRepository.findByProductIdOrderByCreatedAt(productId).stream().map(ProductBarcodeService::toDto).toList();
    }

    private void audit(AuthorizedContext ctx, Product product, String action, String barcode) {
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .category(AuditCategory.DATA).action(action).entityType("product_barcode").entityId(product.getId())
                .details(Map.of("barcode", barcode, "product", product.getCode())).build());
    }

    static BarcodeDto toDto(ProductBarcode b) {
        return new BarcodeDto(b.getId(), b.getBarcode(), b.getBarcodeType(), b.isPrimary(), b.getCreatedAt());
    }
}
