package com.finsure.pharmacy.sales;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.exception.BusinessException;
import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import com.finsure.configuration.sequence.NumberSequenceService;
import com.finsure.pharmacy.inventory.InventorySupport;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Permissions and shared plumbing of the sales services. */
@Component
@RequiredArgsConstructor
public class SalesSupport {

    public static final String VIEW = "SALES_VIEW";
    public static final String CREATE = "SALES_CREATE";
    public static final String DISCOUNT_OVERRIDE = "SALES_DISCOUNT_OVERRIDE";
    public static final String BATCH_OVERRIDE = "SALES_BATCH_OVERRIDE";
    public static final String CREDIT = "SALES_CREDIT";
    public static final String RETURN = "SALES_RETURN";
    public static final String RECEIPT_MANAGE = "CUSTOMER_RECEIPT_MANAGE";
    public static final String LEDGER_VIEW = "CUSTOMER_LEDGER_VIEW";

    private final InventorySupport inventory;
    private final ConfigurationService configurationService;
    private final NumberSequenceService sequenceService;
    private final NamedParameterJdbcTemplate jdbc;
    private final AuditService auditService;

    public InventorySupport inventory() {
        return inventory;
    }

    private static ConfigChain storeChain(AuthorizedContext ctx) {
        return new ConfigChain(null, ctx.storeId(), ctx.organizationId());
    }

    public String config(AuthorizedContext ctx, String key) {
        return configurationService.getString(key, storeChain(ctx));
    }

    /** Tenders enabled at the store (billing.payment_methods). */
    public Set<String> paymentMethods(AuthorizedContext ctx) {
        JsonNode node = configurationService.resolve("billing.payment_methods", storeChain(ctx)).value();
        Set<String> modes = new LinkedHashSet<>();
        if (node != null && node.isArray()) {
            node.forEach(n -> modes.add(n.asText()));
        }
        return modes;
    }

    /**
     * Next invoice number: prefix/FY/number, numbered per store or per GST registration
     * (billing.invoice_sequence_scope), padded to billing.invoice_number_padding digits.
     */
    public String nextInvoiceNumber(AuthorizedContext ctx, LocalDate date) {
        String prefix = config(ctx, "billing.invoice_prefix");
        int padding = Integer.parseInt(config(ctx, "billing.invoice_number_padding"));
        int startMonth = configurationService.getInt("general.financial_year_start_month",
                ConfigChain.of(ctx.organizationLevel()));
        String year = InventorySupport.financialYear(date, startMonth);
        String scope = configurationService.getString("billing.invoice_sequence_scope", ConfigChain.of(ctx.organizationLevel()));
        String scopeType = "STORE";
        UUID scopeId = ctx.storeId();
        if ("GST_REGISTRATION".equals(scope)) {
            // Stores sharing a GSTIN share its series; the scope id is derived from the GSTIN.
            String gstin = jdbc.query("SELECT gstin FROM stores WHERE id = :id",
                    Map.of("id", ctx.storeId()), rs -> rs.next() ? rs.getString(1) : null);
            if (gstin != null) {
                scopeType = "GST_REGISTRATION";
                scopeId = UUID.nameUUIDFromBytes(gstin.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        String full = (prefix == null || prefix.isEmpty() ? "" : prefix.endsWith("/") ? prefix : prefix + "/") + year + "/";
        return sequenceService.next(ctx.tenantId(), "SALES_INVOICE", scopeType, scopeId, year, full, padding);
    }

    public record CustomerRow(UUID id, String code, String name, String mobile, String gstin, String stateCode,
                              BigDecimal creditLimit, int creditDays, BigDecimal openingBalance, String status) {
    }

    public CustomerRow customer(AuthorizedContext ctx, UUID customerId, boolean lock) {
        CustomerRow c = jdbc.query("""
                        SELECT id, code, name, mobile, gstin, state_code, credit_limit, credit_days, opening_balance, status
                        FROM customers WHERE id = :id AND organization_id = :orgId""" + (lock ? " FOR UPDATE" : ""),
                Map.of("id", customerId, "orgId", ctx.organizationId()),
                rs -> rs.next() ? new CustomerRow(rs.getObject("id", UUID.class), rs.getString("code"),
                        rs.getString("name"), rs.getString("mobile"), rs.getString("gstin"), rs.getString("state_code"),
                        rs.getBigDecimal("credit_limit"), rs.getInt("credit_days"), rs.getBigDecimal("opening_balance"),
                        rs.getString("status")) : null);
        if (c == null) {
            throw BusinessException.badRequest("INVALID_REFERENCE", "customerId", "Customer not found");
        }
        return c;
    }

    /** What the customer owes across the organization: opening balance + debits − credits. */
    public BigDecimal balance(CustomerRow c) {
        BigDecimal ledger = jdbc.queryForObject("""
                        SELECT coalesce(sum(debit - credit), 0) FROM customer_ledger_entries WHERE customer_id = :id""",
                Map.of("id", c.id()), BigDecimal.class);
        return c.openingBalance().add(ledger == null ? BigDecimal.ZERO : ledger);
    }

    public String storeState(AuthorizedContext ctx) {
        return jdbc.query("""
                        SELECT coalesce(substring(s.gstin FROM 1 FOR 2), s.state_code) AS state FROM stores s WHERE s.id = :id""",
                Map.of("id", ctx.storeId()), rs -> rs.next() ? rs.getString("state") : null);
    }

    /** REGULAR stores charge GST; COMPOSITION and UNREGISTERED stores bill without tax. */
    public String storeGstScheme(AuthorizedContext ctx) {
        return jdbc.query("SELECT gst_scheme FROM stores WHERE id = :id", Map.of("id", ctx.storeId()),
                rs -> rs.next() ? rs.getString("gst_scheme") : "REGULAR");
    }

    public static boolean chargesGst(String gstScheme) {
        return "REGULAR".equals(gstScheme);
    }

    public void ledger(AuthorizedContext ctx, UUID storeId, UUID customerId, LocalDate date, String type,
                       BigDecimal debit, BigDecimal credit, String referenceType, UUID referenceId, String referenceNo,
                       String narration) {
        if (debit.signum() == 0 && credit.signum() == 0) {
            return;
        }
        jdbc.update("""
                        INSERT INTO customer_ledger_entries (tenant_id, organization_id, store_id, customer_id, entry_date,
                            entry_type, debit, credit, reference_type, reference_id, reference_no, narration, created_by)
                        VALUES (:tenantId, :orgId, :storeId, :customerId, :date, :type, :debit, :credit, :refType, :refId,
                            :refNo, :narration, :userId)""",
                new MapSqlParameterSource().addValue("tenantId", ctx.tenantId()).addValue("orgId", ctx.organizationId())
                        .addValue("storeId", storeId).addValue("customerId", customerId).addValue("date", date)
                        .addValue("type", type).addValue("debit", debit).addValue("credit", credit)
                        .addValue("refType", referenceType).addValue("refId", referenceId)
                        .addValue("refNo", referenceNo).addValue("narration", narration)
                        .addValue("userId", ctx.userId()));
    }

    public void audit(AuthorizedContext ctx, UUID storeId, String entityType, UUID entityId, String action,
                      Map<String, Object> details) {
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .storeId(storeId).actorUserId(ctx.userId()).category(AuditCategory.DATA).action(action)
                .entityType(entityType).entityId(entityId).details(details == null ? Map.of() : new HashMap<>(details))
                .build());
    }

    public static Instant instant(ResultSet rs, String column) throws SQLException {
        var ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}
