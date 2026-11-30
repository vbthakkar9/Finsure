package com.finsure.pharmacy.customer;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.common.PartyRules;
import com.finsure.pharmacy.customer.dto.CustomerDtos.CustomerDto;
import com.finsure.pharmacy.customer.dto.CustomerDtos.CustomerRequest;
import com.finsure.pharmacy.customer.entity.Customer;
import com.finsure.pharmacy.customer.repository.CustomerRepository;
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
 * Customers of the organization, shared by all its stores. Counter staff may add customers
 * (CUSTOMER_MANAGE is a store-level permission). Mobile number and GSTIN identify a customer
 * and are unique within the organization.
 */
@Service
@RequiredArgsConstructor
public class CustomerService {

    static final String VIEW = "CUSTOMER_VIEW";
    static final String MANAGE = "CUSTOMER_MANAGE";

    private final CustomerRepository repository;
    private final MasterDataSupport support;
    private final AuditService auditService;
    private final NamedParameterJdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public PageResponse<CustomerDto> list(String query, String type, String status, int page, int size) {
        AuthorizedContext ctx = support.context(VIEW);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", ctx.organizationId())
                .addValue("q", MasterDataSupport.like(query), Types.VARCHAR)
                .addValue("type", text(type), Types.VARCHAR)
                .addValue("status", text(status), Types.VARCHAR)
                .addValue("limit", safeSize)
                .addValue("offset", (long) safePage * safeSize);
        String where = """
                 FROM customers WHERE organization_id = :orgId
                  AND (CAST(:type AS varchar) IS NULL OR customer_type = CAST(:type AS varchar))
                  AND (CAST(:status AS varchar) IS NULL OR status = CAST(:status AS varchar))
                  AND (CAST(:q AS varchar) IS NULL OR lower(name) LIKE CAST(:q AS varchar)
                       OR lower(code) LIKE CAST(:q AS varchar) OR coalesce(mobile, '') LIKE CAST(:q AS varchar)
                       OR lower(coalesce(gstin, '')) LIKE CAST(:q AS varchar))
                """;
        Long total = jdbc.queryForObject("SELECT count(*) " + where, params, Long.class);
        List<UUID> ids = jdbc.queryForList("SELECT id " + where + " ORDER BY lower(name), code LIMIT :limit OFFSET :offset",
                params, UUID.class);
        Map<UUID, Customer> byId = new HashMap<>();
        repository.findAllById(ids).forEach(c -> byId.put(c.getId(), c));
        List<CustomerDto> items = ids.stream().map(byId::get).map(CustomerService::toDto).toList();
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public CustomerDto get(UUID id) {
        AuthorizedContext ctx = support.context(VIEW);
        return toDto(load(ctx, id));
    }

    @Transactional
    public CustomerDto create(CustomerRequest request) {
        AuthorizedContext ctx = support.context(MANAGE);
        Customer customer = new Customer();
        customer.setTenantId(ctx.tenantId());
        customer.setOrganizationId(ctx.organizationId());
        apply(ctx, customer, request);
        customer.setCode(support.code(ctx, "CUSTOMER_CODE", "customer.code_prefix", request.code(),
                code -> repository.existsByOrganizationIdAndCode(ctx.organizationId(), code), "DUPLICATE_CODE"));
        customer.setStatus("ACTIVE");
        customer = repository.saveAndFlush(customer);
        CustomerDto dto = toDto(customer);
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .storeId(ctx.storeId()).category(AuditCategory.DATA).action("CUSTOMER_CREATED").entityType("customer")
                .entityId(customer.getId()).after(dto).build());
        return dto;
    }

    @Transactional
    public CustomerDto update(UUID id, CustomerRequest request) {
        AuthorizedContext ctx = support.context(MANAGE);
        Customer customer = load(ctx, id);
        MasterDataSupport.checkVersion(customer.getVersion(), request.version(), Customer.class, id);
        CustomerDto before = toDto(customer);
        apply(ctx, customer, request);
        if (StringUtils.hasText(request.code()) && !request.code().trim().equalsIgnoreCase(customer.getCode())) {
            customer.setCode(support.code(ctx, "CUSTOMER_CODE", "customer.code_prefix", request.code(),
                    code -> repository.existsByOrganizationIdAndCode(ctx.organizationId(), code), "DUPLICATE_CODE"));
        }
        if (request.status() != null) {
            customer.setStatus(request.status());
        }
        CustomerDto after = toDto(repository.saveAndFlush(customer));
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .storeId(ctx.storeId()).category(AuditCategory.DATA).action("CUSTOMER_UPDATED").entityType("customer")
                .entityId(id).before(before).after(after).build());
        return after;
    }

    private void apply(AuthorizedContext ctx, Customer c, CustomerRequest r) {
        String gstin = PartyRules.gstin(r.gstin());
        String mobile = text(r.mobile());
        if (mobile != null) {
            repository.findFirstByOrganizationIdAndMobile(ctx.organizationId(), mobile)
                    .filter(other -> !other.getId().equals(c.getId()))
                    .ifPresent(other -> {
                        throw BusinessException.conflict("DUPLICATE_MOBILE", "mobile",
                                "Mobile " + mobile + " belongs to customer " + other.getName() + " (" + other.getCode() + ")");
                    });
        }
        if (gstin != null) {
            repository.findFirstByOrganizationIdAndGstin(ctx.organizationId(), gstin)
                    .filter(other -> !other.getId().equals(c.getId()))
                    .ifPresent(other -> {
                        throw BusinessException.conflict("DUPLICATE_GSTIN", "gstin",
                                "GSTIN " + gstin + " belongs to customer " + other.getName() + " (" + other.getCode() + ")");
                    });
        }
        PartyRules.applyCommon(c, r.name(), mobile, r.email(), gstin, r.drugLicenseNo(), r.addressLine1(),
                r.addressLine2(), r.city(), r.stateCode(), r.pincode());
        c.setCustomerType(r.customerType() != null ? r.customerType() : "RETAIL");
        c.setCreditLimit(r.creditLimit() != null ? r.creditLimit() : BigDecimal.ZERO);
        c.setCreditDays(r.creditDays() != null ? r.creditDays() : 0);
        c.setOpeningBalance(r.openingBalance() != null ? r.openingBalance() : BigDecimal.ZERO);
    }

    private Customer load(AuthorizedContext ctx, UUID id) {
        return repository.findByIdAndOrganizationId(id, ctx.organizationId())
                .orElseThrow(() -> BusinessException.notFound("Customer"));
    }

    static CustomerDto toDto(Customer c) {
        return new CustomerDto(c.getId(), c.getCode(), c.getName(), c.getCustomerType(), c.getMobile(), c.getEmail(),
                c.getGstin(), c.getDrugLicenseNo(), c.getAddressLine1(), c.getAddressLine2(), c.getCity(),
                c.getStateCode(), c.getPincode(), c.getCreditLimit(), c.getCreditDays(), c.getOpeningBalance(),
                c.getStatus(), c.getVersion(), c.getCreatedAt());
    }
}
