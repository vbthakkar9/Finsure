package com.finsure.pharmacy.product;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.common.validation.Barcodes;
import com.finsure.pharmacy.catalog.CatalogService;
import com.finsure.pharmacy.catalog.entity.Manufacturer;
import com.finsure.pharmacy.catalog.entity.MeasurementUnit;
import com.finsure.pharmacy.catalog.entity.ProductCategory;
import com.finsure.pharmacy.catalog.entity.TaxCategory;
import com.finsure.pharmacy.catalog.repository.ManufacturerRepository;
import com.finsure.pharmacy.catalog.repository.MeasurementUnitRepository;
import com.finsure.pharmacy.catalog.repository.ProductCategoryRepository;
import com.finsure.pharmacy.catalog.repository.TaxCategoryRepository;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.product.dto.ProductDtos.BarcodeDto;
import com.finsure.pharmacy.product.dto.ProductDtos.HistoryEntry;
import com.finsure.pharmacy.product.dto.ProductDtos.ProductDto;
import com.finsure.pharmacy.product.dto.ProductDtos.ProductListItem;
import com.finsure.pharmacy.product.dto.ProductDtos.ProductRequest;
import com.finsure.pharmacy.product.dto.ProductDtos.SimilarProduct;
import com.finsure.pharmacy.product.dto.ProductDtos.StoreValues;
import com.finsure.pharmacy.product.entity.Product;
import com.finsure.pharmacy.product.entity.StoreProductSetting;
import com.finsure.pharmacy.product.repository.ProductBarcodeRepository;
import com.finsure.pharmacy.product.repository.ProductRepository;
import com.finsure.pharmacy.product.repository.StoreProductSettingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static com.finsure.pharmacy.common.MasterDataSupport.checkVersion;
import static com.finsure.pharmacy.common.MasterDataSupport.text;

/**
 * The organization's shared product catalogue. Every store sees the same products; in a store
 * context lists and details also carry that store's effective price and availability.
 */
@Service
@RequiredArgsConstructor
public class ProductService {

    static final String VIEW = "PRODUCT_VIEW";
    static final String MANAGE = "PRODUCT_MANAGE";

    private final ProductRepository productRepository;
    private final ProductBarcodeRepository barcodeRepository;
    private final StoreProductSettingRepository storeSettingRepository;
    private final MeasurementUnitRepository unitRepository;
    private final TaxCategoryRepository taxRepository;
    private final ProductCategoryRepository categoryRepository;
    private final ManufacturerRepository manufacturerRepository;
    private final CatalogService catalogService;
    private final ProductBarcodeService barcodeService;
    private final MasterDataSupport support;
    private final AuditService auditService;
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    private static final String LIST_FROM = """
             FROM products p
             JOIN units pu ON pu.id = p.pack_unit_id
             JOIN tax_categories t ON t.id = p.tax_category_id
             LEFT JOIN manufacturers m ON m.id = p.manufacturer_id
             LEFT JOIN product_categories c ON c.id = p.category_id
             LEFT JOIN product_barcodes b ON b.product_id = p.id AND b.is_primary
             LEFT JOIN store_product_settings sps ON sps.product_id = p.id AND sps.store_id = CAST(:storeId AS uuid)
            WHERE p.organization_id = :orgId
              AND (CAST(:status AS varchar) IS NULL OR p.status = CAST(:status AS varchar))
              AND (CAST(:schedule AS varchar) IS NULL OR p.schedule = CAST(:schedule AS varchar))
              AND (CAST(:manufacturerId AS uuid) IS NULL OR p.manufacturer_id = CAST(:manufacturerId AS uuid))
              AND (CAST(:categoryId AS uuid) IS NULL OR p.category_id = CAST(:categoryId AS uuid)
                   OR c.parent_id = CAST(:categoryId AS uuid))
              AND (CAST(:q AS varchar) IS NULL OR lower(p.name) LIKE CAST(:q AS varchar)
                   OR lower(p.code) LIKE CAST(:q AS varchar)
                   OR lower(coalesce(p.generic_name, '')) LIKE CAST(:q AS varchar)
                   OR EXISTS (SELECT 1 FROM product_barcodes pb WHERE pb.product_id = p.id
                              AND pb.barcode = CAST(:barcode AS varchar)))
            """;

    @Transactional(readOnly = true)
    public PageResponse<ProductListItem> list(String query, UUID categoryId, UUID manufacturerId, String schedule,
                                              String status, int page, int size) {
        AuthorizedContext ctx = support.context(VIEW);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", ctx.organizationId())
                .addValue("storeId", ctx.storeId(), Types.OTHER)
                .addValue("status", text(status), Types.VARCHAR)
                .addValue("schedule", text(schedule), Types.VARCHAR)
                .addValue("manufacturerId", manufacturerId, Types.OTHER)
                .addValue("categoryId", categoryId, Types.OTHER)
                .addValue("q", MasterDataSupport.like(query), Types.VARCHAR)
                .addValue("barcode", Barcodes.normalize(text(query)), Types.VARCHAR)
                .addValue("limit", safeSize)
                .addValue("offset", (long) safePage * safeSize);
        Long total = jdbc.queryForObject("SELECT count(*) " + LIST_FROM, params, Long.class);
        List<ProductListItem> items = jdbc.query("""
                        SELECT p.id, p.code, p.name, p.strength, p.generic_name, m.name AS manufacturer_name,
                               c.name AS category_name, pu.code AS pack_unit_code, p.units_per_pack, p.mrp,
                               p.selling_price, sps.selling_price AS store_price, coalesce(sps.is_active, TRUE) AS store_active,
                               t.gst_rate, p.schedule, p.prescription_required, b.barcode AS primary_barcode, p.status
                        """ + LIST_FROM + " ORDER BY lower(p.name), p.strength, p.code LIMIT :limit OFFSET :offset",
                params, ProductService::listItem);
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    private static ProductListItem listItem(ResultSet rs, int row) throws SQLException {
        BigDecimal storePrice = rs.getBigDecimal("store_price");
        BigDecimal selling = rs.getBigDecimal("selling_price");
        boolean active = "ACTIVE".equals(rs.getString("status"));
        return new ProductListItem(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                rs.getString("strength"), rs.getString("generic_name"), rs.getString("manufacturer_name"),
                rs.getString("category_name"), rs.getString("pack_unit_code"), rs.getInt("units_per_pack"),
                rs.getBigDecimal("mrp"), selling, storePrice != null ? storePrice : selling, storePrice != null,
                rs.getBigDecimal("gst_rate"), rs.getString("schedule"), rs.getBoolean("prescription_required"),
                rs.getString("primary_barcode"), rs.getString("status"), active && rs.getBoolean("store_active"));
    }

    @Transactional(readOnly = true)
    public ProductDto get(UUID id) {
        AuthorizedContext ctx = support.context(VIEW);
        return toDto(load(ctx, id), ctx.storeId());
    }

    /** Barcode scan: the product with the barcode, with the selected store's values. */
    @Transactional(readOnly = true)
    public ProductDto lookup(String barcode) {
        AuthorizedContext ctx = support.context(VIEW);
        return barcodeRepository.findByOrganizationIdAndBarcode(ctx.organizationId(), Barcodes.normalize(barcode))
                .map(b -> toDto(load(ctx, b.getProductId()), ctx.storeId()))
                .orElseThrow(() -> BusinessException.notFound("Product with barcode " + barcode));
    }

    /** Products whose name or generic name resembles the given name (duplicate warning in forms). */
    @Transactional(readOnly = true)
    public List<SimilarProduct> similar(String name, UUID excludeId) {
        AuthorizedContext ctx = support.context(VIEW);
        if (!StringUtils.hasText(name) || name.trim().length() < 3) {
            return List.of();
        }
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", ctx.organizationId())
                .addValue("q", MasterDataSupport.like(name), Types.VARCHAR)
                .addValue("prefix", name.trim().toLowerCase(Locale.ROOT), Types.VARCHAR)
                .addValue("excludeId", excludeId, Types.OTHER);
        return jdbc.query("""
                SELECT p.id, p.code, p.name, p.strength, m.name AS manufacturer_name, p.status
                FROM products p LEFT JOIN manufacturers m ON m.id = p.manufacturer_id
                WHERE p.organization_id = :orgId
                  AND (CAST(:excludeId AS uuid) IS NULL OR p.id <> CAST(:excludeId AS uuid))
                  AND (lower(p.name) LIKE CAST(:q AS varchar) OR lower(coalesce(p.generic_name, '')) LIKE CAST(:q AS varchar))
                ORDER BY (lower(p.name) = CAST(:prefix AS varchar)) DESC, lower(p.name)
                LIMIT 10""", params, (rs, i) -> new SimilarProduct(rs.getObject("id", UUID.class), rs.getString("code"),
                rs.getString("name"), rs.getString("strength"), rs.getString("manufacturer_name"), rs.getString("status")));
    }

    @Transactional
    public ProductDto create(ProductRequest request) {
        return createInternal(support.context(MANAGE), request);
    }

    /** Creates a product in the caller's transaction with all catalogue rules (also used by the Excel import). */
    @Transactional(propagation = Propagation.MANDATORY)
    public ProductDto createInternal(AuthorizedContext ctx, ProductRequest request) {
        Product product = new Product();
        product.setTenantId(ctx.tenantId());
        product.setOrganizationId(ctx.organizationId());
        apply(ctx, product, request);
        assertNotDuplicate(ctx, product);
        product.setCode(support.code(ctx, "PRODUCT_CODE", "product.code_prefix", request.code(),
                code -> productRepository.existsByOrganizationIdAndCode(ctx.organizationId(), code), "DUPLICATE_CODE"));
        product.setStatus("ACTIVE");
        product = productRepository.saveAndFlush(product);
        if (StringUtils.hasText(request.barcode())) {
            barcodeService.addInternal(ctx, product, request.barcode(), "barcode");
        }
        ProductDto dto = toDto(product, null);
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .category(AuditCategory.DATA).action("PRODUCT_CREATED").entityType("product").entityId(product.getId())
                .after(dto).build());
        return dto;
    }

    @Transactional
    public ProductDto update(UUID id, ProductRequest request) {
        AuthorizedContext ctx = support.context(MANAGE);
        Product product = productRepository.lockByIdAndOrganizationId(id, ctx.organizationId())
                .orElseThrow(() -> BusinessException.notFound("Product"));
        checkVersion(product.getVersion(), request.version(), Product.class, id);
        ProductDto before = toDto(product, null);
        apply(ctx, product, request);
        if (StringUtils.hasText(request.code()) && !request.code().trim().equalsIgnoreCase(product.getCode())) {
            product.setCode(support.code(ctx, "PRODUCT_CODE", "product.code_prefix", request.code(),
                    code -> productRepository.existsByOrganizationIdAndCode(ctx.organizationId(), code), "DUPLICATE_CODE"));
        }
        if (request.status() != null) {
            product.setStatus(request.status());
        }
        assertNotDuplicate(ctx, product);
        assertMrpCoversStorePrices(product);
        product = productRepository.saveAndFlush(product);
        ProductDto after = toDto(product, null);
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .category(AuditCategory.DATA).action("PRODUCT_UPDATED").entityType("product").entityId(id)
                .before(before).after(after).build());
        return after;
    }

    /** Audit trail of the product, its barcodes and its store settings, newest first. */
    @Transactional(readOnly = true)
    public PageResponse<HistoryEntry> history(UUID id, int page, int size) {
        AuthorizedContext ctx = support.context(VIEW);
        load(ctx, id);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", ctx.organizationId())
                .addValue("id", id)
                .addValue("limit", safeSize)
                .addValue("offset", (long) safePage * safeSize);
        String where = """
                 FROM audit_logs a
                 LEFT JOIN users u ON u.id = a.actor_user_id
                 LEFT JOIN user_profiles up ON up.user_id = a.actor_user_id
                 LEFT JOIN stores s ON s.id = a.store_id
                WHERE a.organization_id = :orgId AND a.entity_id = :id
                  AND a.entity_type IN ('product', 'product_barcode', 'store_product') AND a.outcome = 'SUCCESS'
                """;
        Long total = jdbc.queryForObject("SELECT count(*) " + where, params, Long.class);
        List<HistoryEntry> items = jdbc.query("""
                        SELECT a.id, a.action, coalesce(up.full_name, u.email) AS actor, a.store_id, s.name AS store_name,
                               a.created_at, a.before_data::text AS before_data, a.after_data::text AS after_data,
                               a.details::text AS details
                        """ + where + " ORDER BY a.created_at DESC, a.id LIMIT :limit OFFSET :offset", params,
                (rs, i) -> new HistoryEntry(rs.getObject("id", UUID.class), rs.getString("action"), rs.getString("actor"),
                        rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                        rs.getTimestamp("created_at").toInstant(), json(rs.getString("before_data")),
                        json(rs.getString("after_data")), json(rs.getString("details"))));
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    // ------------------------------------------------------------ rules

    private void apply(AuthorizedContext ctx, Product p, ProductRequest r) {
        UUID orgId = ctx.organizationId();
        MeasurementUnit packUnit = reference(p.getPackUnitId(), r.packUnitId(),
                id -> unitRepository.findByIdAndOrganizationId(id, orgId), "packUnitId", "pack unit");
        MeasurementUnit baseUnit = reference(p.getBaseUnitId(), r.baseUnitId(),
                id -> unitRepository.findByIdAndOrganizationId(id, orgId), "baseUnitId", "base unit");
        TaxCategory tax = reference(p.getTaxCategoryId(), r.taxCategoryId(),
                id -> taxRepository.findByIdAndOrganizationId(id, orgId), "taxCategoryId", "tax category");
        Manufacturer manufacturer = r.manufacturerId() == null ? null : reference(p.getManufacturerId(), r.manufacturerId(),
                id -> manufacturerRepository.findByIdAndOrganizationId(id, orgId), "manufacturerId", "manufacturer");
        ProductCategory category = r.categoryId() == null ? null : reference(p.getCategoryId(), r.categoryId(),
                id -> categoryRepository.findByIdAndOrganizationId(id, orgId), "categoryId", "category");

        int minDigits = support.configInt(ctx, "gst.hsn_min_digits");
        String hsn = r.hsnCode().trim();
        if (hsn.length() < minDigits) {
            throw BusinessException.badRequest("HSN_TOO_SHORT", "hsnCode",
                    "The HSN code needs at least " + minDigits + " digits");
        }
        ProductPriceRules.validate(r.mrp(), r.sellingPrice(), r.ptr(), r.pts());

        p.setName(r.name().trim());
        p.setGenericName(text(r.genericName()));
        p.setComposition(text(r.composition()));
        p.setManufacturerId(manufacturer == null ? null : manufacturer.getId());
        p.setCategoryId(category == null ? null : category.getId());
        p.setProductType(r.productType());
        p.setDosageForm(text(r.dosageForm()));
        p.setStrength(text(r.strength()));
        p.setPackUnitId(packUnit.getId());
        p.setBaseUnitId(baseUnit.getId());
        p.setUnitsPerPack(r.unitsPerPack());
        p.setAllowLooseSale(r.allowLooseSale() && r.unitsPerPack() > 1);
        p.setHsnCode(hsn);
        p.setTaxCategoryId(tax.getId());
        p.setMrp(r.mrp());
        p.setPurchasePrice(r.purchasePrice());
        p.setSellingPrice(r.sellingPrice());
        p.setPtr(r.ptr());
        p.setPts(r.pts());
        p.setSchedule(r.schedule());
        p.setPrescriptionRequired(ProductPriceRules.prescriptionRequired(r.schedule(), r.prescriptionRequired()));
    }

    /**
     * A referenced master record of the organization. A newly chosen record must be active; a
     * product keeps a reference that was deactivated after it was chosen.
     */
    private <T extends com.finsure.pharmacy.common.OrganizationOwnedEntity> T reference(
            UUID current, UUID requested, java.util.function.Function<UUID, java.util.Optional<T>> finder,
            String field, String what) {
        if (requested.equals(current)) {
            return finder.apply(requested).orElseThrow(() -> BusinessException.notFound(what));
        }
        return catalogService.activeReference(finder, requested, field, what);
    }

    /** Same name, strength, manufacturer and pack size means the same product. */
    private void assertNotDuplicate(AuthorizedContext ctx, Product p) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", ctx.organizationId())
                .addValue("name", p.getName().toLowerCase(Locale.ROOT))
                .addValue("strength", p.getStrength() == null ? "" : p.getStrength().toLowerCase(Locale.ROOT))
                .addValue("manufacturerId", p.getManufacturerId(), Types.OTHER)
                .addValue("units", p.getUnitsPerPack())
                .addValue("id", p.getId(), Types.OTHER);
        List<String> codes = jdbc.queryForList("""
                SELECT code FROM products
                WHERE organization_id = :orgId AND lower(name) = :name AND lower(coalesce(strength, '')) = :strength
                  AND manufacturer_id IS NOT DISTINCT FROM CAST(:manufacturerId AS uuid) AND units_per_pack = :units
                  AND (CAST(:id AS uuid) IS NULL OR id <> CAST(:id AS uuid))
                LIMIT 1""", params, String.class);
        if (!codes.isEmpty()) {
            throw BusinessException.conflict("DUPLICATE_PRODUCT", "name",
                    "The same product already exists (" + codes.get(0) + ")");
        }
    }

    /** Lowering the MRP below a store's selling price would make that store sell above MRP. */
    private void assertMrpCoversStorePrices(Product p) {
        BigDecimal highest = storeSettingRepository.findByProductId(p.getId()).stream()
                .map(StoreProductSetting::getSellingPrice).filter(java.util.Objects::nonNull)
                .max(BigDecimal::compareTo).orElse(null);
        if (highest != null && highest.compareTo(p.getMrp()) > 0) {
            throw BusinessException.badRequest("MRP_BELOW_STORE_PRICE", "mrp",
                    "A store sells this product at " + highest.toPlainString()
                            + ". Lower that store price before lowering the MRP.");
        }
    }

    // ------------------------------------------------------------ mapping

    Product load(AuthorizedContext ctx, UUID id) {
        return productRepository.findByIdAndOrganizationId(id, ctx.organizationId())
                .orElseThrow(() -> BusinessException.notFound("Product"));
    }

    ProductDto toDto(Product p, UUID storeId) {
        MeasurementUnit pack = unitRepository.findById(p.getPackUnitId()).orElseThrow();
        MeasurementUnit base = unitRepository.findById(p.getBaseUnitId()).orElseThrow();
        TaxCategory tax = taxRepository.findById(p.getTaxCategoryId()).orElseThrow();
        String manufacturer = p.getManufacturerId() == null ? null
                : manufacturerRepository.findById(p.getManufacturerId()).map(Manufacturer::getName).orElse(null);
        String category = p.getCategoryId() == null ? null
                : categoryRepository.findById(p.getCategoryId()).map(ProductCategory::getName).orElse(null);
        List<BarcodeDto> barcodes = barcodeRepository.findByProductIdOrderByCreatedAt(p.getId()).stream()
                .map(ProductBarcodeService::toDto).toList();
        StoreValues store = storeId == null ? null : storeValues(p, storeId,
                storeSettingRepository.findByStoreIdAndProductId(storeId, p.getId()).orElse(null));
        return new ProductDto(p.getId(), p.getCode(), p.getName(), p.getGenericName(), p.getComposition(),
                p.getManufacturerId(), manufacturer, p.getCategoryId(), category, p.getProductType(), p.getDosageForm(),
                p.getStrength(), pack.getId(), pack.getCode(), base.getId(), base.getCode(), p.getUnitsPerPack(),
                p.isAllowLooseSale(), p.getHsnCode(), tax.getId(), tax.getName(), tax.getGstRate(), p.getMrp(),
                p.getPurchasePrice(), p.getSellingPrice(), p.getPtr(), p.getPts(), p.getSchedule(),
                p.isPrescriptionRequired(), p.getStatus(), barcodes, store, p.getVersion(), p.getCreatedAt(),
                p.getUpdatedAt());
    }

    static StoreValues storeValues(Product p, UUID storeId, StoreProductSetting s) {
        boolean overridden = s != null && s.getSellingPrice() != null;
        boolean activeInStore = s == null || s.isActive();
        return new StoreValues(storeId, overridden ? s.getSellingPrice() : p.getSellingPrice(), overridden,
                activeInStore, activeInStore && p.isActive(), s == null ? null : s.getMinStock(),
                s == null ? null : s.getReorderLevel(), s == null ? null : s.getReorderQuantity(),
                s == null ? null : s.getShelfLocation());
    }

    private JsonNode json(String value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.readTree(value);
        } catch (Exception e) {
            return null;
        }
    }

    static Map<String, Object> summary(Product p) {
        return Map.of("code", p.getCode(), "name", p.getName());
    }
}
