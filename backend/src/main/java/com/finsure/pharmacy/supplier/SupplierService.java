package com.finsure.pharmacy.supplier;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.common.validation.IndianTaxIds;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.common.PartyRules;
import com.finsure.pharmacy.supplier.dto.SupplierDtos.SupplierDto;
import com.finsure.pharmacy.supplier.dto.SupplierDtos.SupplierRequest;
import com.finsure.pharmacy.supplier.entity.Supplier;
import com.finsure.pharmacy.supplier.repository.SupplierRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.sql.Types;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.finsure.pharmacy.common.MasterDataSupport.text;

/**
 * Suppliers of the organization. A GSTIN is unique within the organization, and the supplier's
 * PAN must be the one embedded in its GSTIN.
 */
@Service
@RequiredArgsConstructor
public class SupplierService {

    static final String VIEW = "SUPPLIER_VIEW";
    static final String MANAGE = "SUPPLIER_MANAGE";

    private final SupplierRepository repository;
    private final MasterDataSupport support;
    private final AuditService auditService;
    private final NamedParameterJdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public PageResponse<SupplierDto> list(String query, String status, int page, int size) {
        AuthorizedContext ctx = support.context(VIEW);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", ctx.organizationId())
                .addValue("q", MasterDataSupport.like(query), Types.VARCHAR)
                .addValue("status", text(status), Types.VARCHAR)
                .addValue("limit", safeSize)
                .addValue("offset", (long) safePage * safeSize);
        String where = """
                 FROM suppliers WHERE organization_id = :orgId
                  AND (CAST(:status AS varchar) IS NULL OR status = CAST(:status AS varchar))
                  AND (CAST(:q AS varchar) IS NULL OR lower(name) LIKE CAST(:q AS varchar)
                       OR lower(code) LIKE CAST(:q AS varchar) OR coalesce(mobile, '') LIKE CAST(:q AS varchar)
                       OR lower(coalesce(gstin, '')) LIKE CAST(:q AS varchar)
                       OR lower(coalesce(contact_person, '')) LIKE CAST(:q AS varchar))
                """;
        Long total = jdbc.queryForObject("SELECT count(*) " + where, params, Long.class);
        List<UUID> ids = jdbc.queryForList("SELECT id " + where + " ORDER BY lower(name), code LIMIT :limit OFFSET :offset",
                params, UUID.class);
        Map<UUID, Supplier> byId = new HashMap<>();
        repository.findAllById(ids).forEach(s -> byId.put(s.getId(), s));
        List<SupplierDto> items = ids.stream().map(byId::get).map(SupplierService::toDto).toList();
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public SupplierDto get(UUID id) {
        AuthorizedContext ctx = support.context(VIEW);
        return toDto(load(ctx, id));
    }

    @Transactional
    public SupplierDto create(SupplierRequest request) {
        AuthorizedContext ctx = support.context(MANAGE);
        Supplier supplier = new Supplier();
        supplier.setTenantId(ctx.tenantId());
        supplier.setOrganizationId(ctx.organizationId());
        apply(ctx, supplier, request);
        supplier.setCode(support.code(ctx, "SUPPLIER_CODE", "supplier.code_prefix", request.code(),
                code -> repository.existsByOrganizationIdAndCode(ctx.organizationId(), code), "DUPLICATE_CODE"));
        supplier.setStatus("ACTIVE");
        supplier = repository.saveAndFlush(supplier);
        SupplierDto dto = toDto(supplier);
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .category(AuditCategory.DATA).action("SUPPLIER_CREATED").entityType("supplier")
                .entityId(supplier.getId()).after(dto).build());
        return dto;
    }

    @Transactional
    public SupplierDto update(UUID id, SupplierRequest request) {
        AuthorizedContext ctx = support.context(MANAGE);
        Supplier supplier = load(ctx, id);
        MasterDataSupport.checkVersion(supplier.getVersion(), request.version(), Supplier.class, id);
        SupplierDto before = toDto(supplier);
        apply(ctx, supplier, request);
        if (StringUtils.hasText(request.code()) && !request.code().trim().equalsIgnoreCase(supplier.getCode())) {
            supplier.setCode(support.code(ctx, "SUPPLIER_CODE", "supplier.code_prefix", request.code(),
                    code -> repository.existsByOrganizationIdAndCode(ctx.organizationId(), code), "DUPLICATE_CODE"));
        }
        if (request.status() != null) {
            supplier.setStatus(request.status());
        }
        SupplierDto after = toDto(repository.saveAndFlush(supplier));
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .category(AuditCategory.DATA).action("SUPPLIER_UPDATED").entityType("supplier")
                .entityId(id).before(before).after(after).build());
        return after;
    }

    private void apply(AuthorizedContext ctx, Supplier s, SupplierRequest r) {
        String gstin = PartyRules.gstin(r.gstin());
        if (gstin == null) {
            throw BusinessException.badRequest("GSTIN_REQUIRED", "gstin", "Enter the supplier's GSTIN");
        }
        String pan = IndianTaxIds.normalize(text(r.pan()));
        if (pan != null && !IndianTaxIds.isValidPan(pan)) {
            throw BusinessException.badRequest("INVALID_PAN", "pan", "Invalid PAN " + pan);
        }
        if (gstin != null) {
            String gstinPan = IndianTaxIds.panOf(gstin);
            if (pan != null && !pan.equals(gstinPan)) {
                throw BusinessException.badRequest("PAN_GSTIN_MISMATCH", "pan",
                        "The PAN must be the one in the GSTIN (" + gstinPan + ")");
            }
            pan = gstinPan;
            String finalGstin = gstin;
            repository.findFirstByOrganizationIdAndGstin(ctx.organizationId(), gstin)
                    .filter(other -> !other.getId().equals(s.getId()))
                    .ifPresent(other -> {
                        throw BusinessException.conflict("DUPLICATE_GSTIN", "gstin",
                                "GSTIN " + finalGstin + " belongs to supplier " + other.getName() + " (" + other.getCode() + ")");
                    });
        }
        PartyRules.applyCommon(s, r.name(), r.mobile(), r.email(), gstin, r.drugLicenseNo(), r.addressLine1(),
                r.addressLine2(), r.city(), r.stateCode(), r.pincode());
        s.setContactPerson(text(r.contactPerson()));
        s.setPhone(text(r.phone()));
        s.setPan(pan);
        s.setCreditDays(r.creditDays() != null ? r.creditDays() : support.configInt(ctx, "purchase.default_credit_days"));
        s.setOpeningBalance(r.openingBalance() != null ? r.openingBalance() : BigDecimal.ZERO);
    }

    private Supplier load(AuthorizedContext ctx, UUID id) {
        return repository.findByIdAndOrganizationId(id, ctx.organizationId())
                .orElseThrow(() -> BusinessException.notFound("Supplier"));
    }

    static SupplierDto toDto(Supplier s) {
        return new SupplierDto(s.getId(), s.getCode(), s.getName(), s.getContactPerson(), s.getMobile(), s.getPhone(),
                s.getEmail(), s.getGstin(), s.getPan(), s.getDrugLicenseNo(), s.getAddressLine1(), s.getAddressLine2(),
                s.getCity(), s.getStateCode(), s.getPincode(), s.getCreditDays(), s.getOpeningBalance(), s.getStatus(),
                s.getVersion(), s.getCreatedAt());
    }
}
