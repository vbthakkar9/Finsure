package com.finsure.pharmacy.catalog;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.CategoryDto;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.CategoryRequest;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.ManufacturerDto;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.ManufacturerRequest;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.TaxCategoryDto;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.TaxCategoryRequest;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.UnitDto;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.UnitRequest;
import com.finsure.pharmacy.catalog.entity.Manufacturer;
import com.finsure.pharmacy.catalog.entity.MeasurementUnit;
import com.finsure.pharmacy.catalog.entity.ProductCategory;
import com.finsure.pharmacy.catalog.entity.TaxCategory;
import com.finsure.pharmacy.catalog.repository.ManufacturerRepository;
import com.finsure.pharmacy.catalog.repository.MeasurementUnitRepository;
import com.finsure.pharmacy.catalog.repository.ProductCategoryRepository;
import com.finsure.pharmacy.catalog.repository.TaxCategoryRepository;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.common.OrganizationOwnedEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.finsure.pharmacy.common.MasterDataSupport.checkVersion;
import static com.finsure.pharmacy.common.MasterDataSupport.text;
import static com.finsure.pharmacy.common.MasterDataSupport.upper;

/**
 * Product setup shared by all stores of the organization: units, GST tax categories, product
 * categories (two levels) and manufacturers. Reading needs PRODUCT_VIEW, changes PRODUCT_MANAGE.
 * Records are never deleted; a record used by an active product cannot be deactivated.
 */
@Service
@RequiredArgsConstructor
public class CatalogService {

    static final String VIEW = "PRODUCT_VIEW";
    static final String MANAGE = "PRODUCT_MANAGE";

    private final MeasurementUnitRepository unitRepository;
    private final TaxCategoryRepository taxRepository;
    private final ProductCategoryRepository categoryRepository;
    private final ManufacturerRepository manufacturerRepository;
    private final MasterDataSupport support;
    private final AuditService auditService;
    private final JdbcTemplate jdbc;

    // ------------------------------------------------------------ units

    @Transactional(readOnly = true)
    public List<UnitDto> units() {
        AuthorizedContext ctx = support.context(VIEW);
        return unitRepository.findByOrganizationIdOrderByName(ctx.organizationId()).stream().map(CatalogService::toDto).toList();
    }

    @Transactional
    public UnitDto createUnit(UnitRequest request) {
        AuthorizedContext ctx = support.context(MANAGE);
        String code = upper(request.code());
        if (unitRepository.existsByOrganizationIdAndCode(ctx.organizationId(), code)) {
            throw BusinessException.conflict("DUPLICATE_CODE", "code", "Unit code " + code + " is already used");
        }
        MeasurementUnit unit = owned(new MeasurementUnit(), ctx);
        unit.setCode(code);
        unit.setName(request.name().trim());
        unit = unitRepository.saveAndFlush(unit);
        created(ctx, "UNIT_CREATED", "unit", unit.getId(), Map.of("code", code));
        return toDto(unit);
    }

    @Transactional
    public UnitDto updateUnit(UUID id, UnitRequest request) {
        AuthorizedContext ctx = support.context(MANAGE);
        MeasurementUnit unit = unitRepository.findByIdAndOrganizationId(id, ctx.organizationId())
                .orElseThrow(() -> BusinessException.notFound("Unit"));
        checkVersion(unit.getVersion(), request.version(), MeasurementUnit.class, id);
        UnitDto before = toDto(unit);
        String code = upper(request.code());
        if (!code.equals(unit.getCode()) && unitRepository.existsByOrganizationIdAndCode(ctx.organizationId(), code)) {
            throw BusinessException.conflict("DUPLICATE_CODE", "code", "Unit code " + code + " is already used");
        }
        unit.setCode(code);
        unit.setName(request.name().trim());
        applyStatus(unit, request.status(), "pack_unit_id = ? OR base_unit_id = ?", "unit");
        UnitDto after = toDto(unitRepository.saveAndFlush(unit));
        updated(ctx, "UNIT_UPDATED", "unit", id, before, after);
        return after;
    }

    // ------------------------------------------------------------ tax categories

    @Transactional(readOnly = true)
    public List<TaxCategoryDto> taxCategories() {
        AuthorizedContext ctx = support.context(VIEW);
        return taxRepository.findByOrganizationIdOrderByName(ctx.organizationId()).stream().map(CatalogService::toDto).toList();
    }

    @Transactional
    public TaxCategoryDto createTaxCategory(TaxCategoryRequest request) {
        AuthorizedContext ctx = support.context(MANAGE);
        String code = upper(request.code());
        if (taxRepository.existsByOrganizationIdAndCode(ctx.organizationId(), code)) {
            throw BusinessException.conflict("DUPLICATE_CODE", "code", "Tax category code " + code + " is already used");
        }
        TaxCategory tax = owned(new TaxCategory(), ctx);
        tax.setCode(code);
        applyTax(tax, request);
        tax = taxRepository.saveAndFlush(tax);
        created(ctx, "TAX_CATEGORY_CREATED", "tax_category", tax.getId(),
                Map.of("code", code, "gstRate", tax.getGstRate(), "taxType", tax.getTaxType()));
        return toDto(tax);
    }

    /** Rate changes apply to future documents; posted invoices keep the rate they were posted with. */
    @Transactional
    public TaxCategoryDto updateTaxCategory(UUID id, TaxCategoryRequest request) {
        AuthorizedContext ctx = support.context(MANAGE);
        TaxCategory tax = taxRepository.findByIdAndOrganizationId(id, ctx.organizationId())
                .orElseThrow(() -> BusinessException.notFound("Tax category"));
        checkVersion(tax.getVersion(), request.version(), TaxCategory.class, id);
        TaxCategoryDto before = toDto(tax);
        String code = upper(request.code());
        if (!code.equals(tax.getCode()) && taxRepository.existsByOrganizationIdAndCode(ctx.organizationId(), code)) {
            throw BusinessException.conflict("DUPLICATE_CODE", "code", "Tax category code " + code + " is already used");
        }
        tax.setCode(code);
        applyTax(tax, request);
        applyStatus(tax, request.status(), "tax_category_id = ?", "tax category");
        TaxCategoryDto after = toDto(taxRepository.saveAndFlush(tax));
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .category(AuditCategory.CONFIGURATION).action("TAX_CATEGORY_UPDATED").entityType("tax_category")
                .entityId(id).before(before).after(after).build());
        return after;
    }

    private static void applyTax(TaxCategory tax, TaxCategoryRequest request) {
        BigDecimal gst = request.gstRate().setScale(2, RoundingMode.HALF_UP);
        BigDecimal cess = (request.cessRate() == null ? BigDecimal.ZERO : request.cessRate()).setScale(2, RoundingMode.HALF_UP);
        if (!"TAXABLE".equals(request.taxType()) && (gst.signum() != 0 || cess.signum() != 0)) {
            throw BusinessException.badRequest("TAX_RATE_NOT_ALLOWED", "gstRate",
                    "Only taxable categories carry a GST or cess rate");
        }
        if ("TAXABLE".equals(request.taxType()) && gst.signum() == 0) {
            throw BusinessException.badRequest("TAX_RATE_REQUIRED", "gstRate",
                    "A taxable category needs a GST rate above 0; use a nil-rated category for 0%");
        }
        tax.setName(request.name().trim());
        tax.setTaxType(request.taxType());
        tax.setGstRate(gst);
        tax.setCessRate(cess);
    }

    // ------------------------------------------------------------ product categories

    @Transactional(readOnly = true)
    public List<CategoryDto> categories() {
        AuthorizedContext ctx = support.context(VIEW);
        List<ProductCategory> all = categoryRepository.findByOrganizationIdOrderByName(ctx.organizationId());
        Map<UUID, String> names = all.stream().collect(Collectors.toMap(ProductCategory::getId, ProductCategory::getName));
        return all.stream().map(c -> toDto(c, names.get(c.getParentId()))).toList();
    }

    @Transactional
    public CategoryDto createCategory(CategoryRequest request) {
        AuthorizedContext ctx = support.context(MANAGE);
        ProductCategory parent = parent(ctx, request.parentId(), null);
        String name = request.name().trim();
        if (categoryRepository.nameExists(ctx.organizationId(), request.parentId(), name, null)) {
            throw BusinessException.conflict("DUPLICATE_NAME", "name", "Category " + name + " already exists");
        }
        ProductCategory category = owned(new ProductCategory(), ctx);
        category.setParentId(parent == null ? null : parent.getId());
        category.setName(name);
        category = categoryRepository.saveAndFlush(category);
        created(ctx, "PRODUCT_CATEGORY_CREATED", "product_category", category.getId(), Map.of("name", name));
        return toDto(category, parent == null ? null : parent.getName());
    }

    @Transactional
    public CategoryDto updateCategory(UUID id, CategoryRequest request) {
        AuthorizedContext ctx = support.context(MANAGE);
        ProductCategory category = categoryRepository.findByIdAndOrganizationId(id, ctx.organizationId())
                .orElseThrow(() -> BusinessException.notFound("Category"));
        checkVersion(category.getVersion(), request.version(), ProductCategory.class, id);
        ProductCategory currentParent = category.getParentId() == null ? null
                : categoryRepository.findById(category.getParentId()).orElse(null);
        CategoryDto before = toDto(category, currentParent == null ? null : currentParent.getName());
        ProductCategory parent = Objects.equals(request.parentId(), category.getParentId()) ? currentParent
                : parent(ctx, request.parentId(), category);
        String name = request.name().trim();
        if (categoryRepository.nameExists(ctx.organizationId(), request.parentId(), name, id)) {
            throw BusinessException.conflict("DUPLICATE_NAME", "name", "Category " + name + " already exists");
        }
        category.setParentId(parent == null ? null : parent.getId());
        category.setName(name);
        applyStatus(category, request.status(), "category_id = ?", "category");
        if (!category.isActive() && categoryRepository.findByOrganizationIdOrderByName(ctx.organizationId()).stream()
                .anyMatch(c -> id.equals(c.getParentId()) && c.isActive())) {
            throw BusinessException.badRequest("IN_USE", "status", "Deactivate the sub-categories first");
        }
        CategoryDto after = toDto(categoryRepository.saveAndFlush(category), parent == null ? null : parent.getName());
        updated(ctx, "PRODUCT_CATEGORY_UPDATED", "product_category", id, before, after);
        return after;
    }

    /** A parent must be an active top-level category; a category with children stays top-level. */
    private ProductCategory parent(AuthorizedContext ctx, UUID parentId, ProductCategory child) {
        if (parentId == null) {
            return null;
        }
        ProductCategory parent = categoryRepository.findByIdAndOrganizationId(parentId, ctx.organizationId())
                .orElseThrow(() -> BusinessException.badRequest("INVALID_REFERENCE", "parentId", "Unknown parent category"));
        if (child != null && (parent.getId().equals(child.getId()) || categoryRepository.existsByParentId(child.getId()))) {
            throw BusinessException.badRequest("CATEGORY_DEPTH", "parentId",
                    "A category with sub-categories cannot become a sub-category");
        }
        if (parent.getParentId() != null) {
            throw BusinessException.badRequest("CATEGORY_DEPTH", "parentId", "Categories have at most two levels");
        }
        MasterDataSupport.requireActive(parent.getStatus(), "The parent category");
        return parent;
    }

    // ------------------------------------------------------------ manufacturers

    @Transactional(readOnly = true)
    public PageResponse<ManufacturerDto> manufacturers(String query, String status, int page, int size) {
        AuthorizedContext ctx = support.context(VIEW);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        String where = """
                 WHERE organization_id = ? AND (CAST(? AS varchar) IS NULL OR status = CAST(? AS varchar))
                   AND (CAST(? AS varchar) IS NULL OR lower(name) LIKE CAST(? AS varchar)
                        OR lower(coalesce(short_name, '')) LIKE CAST(? AS varchar))""";
        String q = MasterDataSupport.like(query);
        String st = text(status);
        Object[] args = {ctx.organizationId(), st, st, q, q, q};
        int[] types = {Types.OTHER, Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.VARCHAR};
        Long total = jdbc.queryForObject("SELECT count(*) FROM manufacturers " + where, args, types, Long.class);
        List<ManufacturerDto> items = jdbc.query(
                "SELECT id, name, short_name, status, version FROM manufacturers " + where
                        + " ORDER BY lower(name) LIMIT " + safeSize + " OFFSET " + ((long) safePage * safeSize),
                args, types, (rs, i) -> new ManufacturerDto(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getString("short_name"), rs.getString("status"), rs.getLong("version")));
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    @Transactional
    public ManufacturerDto createManufacturer(ManufacturerRequest request) {
        AuthorizedContext ctx = support.context(MANAGE);
        String name = request.name().trim();
        if (manufacturerRepository.nameExists(ctx.organizationId(), name, null)) {
            throw BusinessException.conflict("DUPLICATE_NAME", "name", "Manufacturer " + name + " already exists");
        }
        Manufacturer m = owned(new Manufacturer(), ctx);
        m.setName(name);
        m.setShortName(text(request.shortName()));
        m = manufacturerRepository.saveAndFlush(m);
        created(ctx, "MANUFACTURER_CREATED", "manufacturer", m.getId(), Map.of("name", name));
        return toDto(m);
    }

    @Transactional
    public ManufacturerDto updateManufacturer(UUID id, ManufacturerRequest request) {
        AuthorizedContext ctx = support.context(MANAGE);
        Manufacturer m = manufacturerRepository.findByIdAndOrganizationId(id, ctx.organizationId())
                .orElseThrow(() -> BusinessException.notFound("Manufacturer"));
        checkVersion(m.getVersion(), request.version(), Manufacturer.class, id);
        ManufacturerDto before = toDto(m);
        String name = request.name().trim();
        if (manufacturerRepository.nameExists(ctx.organizationId(), name, id)) {
            throw BusinessException.conflict("DUPLICATE_NAME", "name", "Manufacturer " + name + " already exists");
        }
        m.setName(name);
        m.setShortName(text(request.shortName()));
        applyStatus(m, request.status(), "manufacturer_id = ?", "manufacturer");
        ManufacturerDto after = toDto(manufacturerRepository.saveAndFlush(m));
        updated(ctx, "MANUFACTURER_UPDATED", "manufacturer", id, before, after);
        return after;
    }

    // ------------------------------------------------------------ lookups for products

    /** The record of this organization, which must be active, or a 400 naming the field. */
    public <T extends OrganizationOwnedEntity> T activeReference(Function<UUID, java.util.Optional<T>> finder, UUID id,
                                                                 String field, String what) {
        T entity = finder.apply(id).orElseThrow(() ->
                BusinessException.badRequest("INVALID_REFERENCE", field, "Unknown " + what));
        if (!entity.isActive()) {
            throw BusinessException.badRequest("INACTIVE_REFERENCE", field, "The " + what + " is inactive");
        }
        return entity;
    }

    // ------------------------------------------------------------ helpers

    private <T extends OrganizationOwnedEntity> T owned(T entity, AuthorizedContext ctx) {
        entity.setTenantId(ctx.tenantId());
        entity.setOrganizationId(ctx.organizationId());
        entity.setStatus("ACTIVE");
        return entity;
    }

    /** Applies a status change; deactivation is refused while an active product uses the record. */
    private void applyStatus(OrganizationOwnedEntity entity, String status, String productCondition, String what) {
        if (status == null || status.equals(entity.getStatus())) {
            return;
        }
        if ("INACTIVE".equals(status)) {
            int params = productCondition.length() - productCondition.replace("?", "").length();
            Object[] args = new Object[params];
            java.util.Arrays.fill(args, entity.getId());
            Boolean used = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM products WHERE status = 'ACTIVE' AND ("
                    + productCondition + "))", Boolean.class, args);
            if (Boolean.TRUE.equals(used)) {
                throw BusinessException.badRequest("IN_USE", "status",
                        "The " + what + " is used by active products and cannot be deactivated");
            }
        }
        entity.setStatus(status);
    }

    private void created(AuthorizedContext ctx, String action, String type, UUID id, Map<String, Object> details) {
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .category(AuditCategory.DATA).action(action).entityType(type).entityId(id).details(details).build());
    }

    private void updated(AuthorizedContext ctx, String action, String type, UUID id, Object before, Object after) {
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .category(AuditCategory.DATA).action(action).entityType(type).entityId(id)
                .before(before).after(after).build());
    }

    static UnitDto toDto(MeasurementUnit u) {
        return new UnitDto(u.getId(), u.getCode(), u.getName(), u.getStatus(), u.getVersion());
    }

    static TaxCategoryDto toDto(TaxCategory t) {
        BigDecimal half = t.getGstRate().divide(BigDecimal.valueOf(2), 3, RoundingMode.HALF_UP);
        return new TaxCategoryDto(t.getId(), t.getCode(), t.getName(), t.getTaxType(), t.getGstRate(), half, half,
                t.getGstRate(), t.getCessRate(), t.getStatus(), t.getVersion());
    }

    static CategoryDto toDto(ProductCategory c, String parentName) {
        return new CategoryDto(c.getId(), c.getParentId(), parentName, c.getName(), c.getStatus(), c.getVersion());
    }

    static ManufacturerDto toDto(Manufacturer m) {
        return new ManufacturerDto(m.getId(), m.getName(), m.getShortName(), m.getStatus(), m.getVersion());
    }
}
