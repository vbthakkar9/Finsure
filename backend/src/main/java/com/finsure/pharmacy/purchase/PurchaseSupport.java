package com.finsure.pharmacy.purchase;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.inventory.InventorySupport;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Permissions and shared plumbing of the purchase services. */
@Component
@RequiredArgsConstructor
public class PurchaseSupport {

    public static final String VIEW = "PURCHASE_VIEW";
    public static final String ORDER_MANAGE = "PURCHASE_ORDER_MANAGE";
    public static final String INVOICE_MANAGE = "PURCHASE_INVOICE_MANAGE";
    public static final String APPROVE = "PURCHASE_APPROVE";
    public static final String RETURN_MANAGE = "PURCHASE_RETURN_MANAGE";
    public static final String PAYMENT_MANAGE = "SUPPLIER_PAYMENT_MANAGE";
    public static final String LEDGER_VIEW = "SUPPLIER_LEDGER_VIEW";

    private final NamedParameterJdbcTemplate jdbc;
    private final AuditService auditService;
    private final InventorySupport inventory;

    public InventorySupport inventory() {
        return inventory;
    }

    public record SupplierRow(UUID id, String code, String name, String stateCode, String gstin, int creditDays,
                              String status, BigDecimal openingBalance) {
    }

    /** A supplier of the organization (400 with a field error when unknown). */
    public SupplierRow supplier(AuthorizedContext ctx, UUID supplierId, boolean requireActive) {
        SupplierRow s = jdbc.query("""
                        SELECT id, code, name, state_code, gstin, credit_days, status, opening_balance
                        FROM suppliers WHERE id = :id AND organization_id = :orgId""",
                Map.of("id", supplierId, "orgId", ctx.organizationId()),
                rs -> rs.next() ? new SupplierRow(rs.getObject("id", UUID.class), rs.getString("code"),
                        rs.getString("name"), rs.getString("state_code"), rs.getString("gstin"),
                        rs.getInt("credit_days"), rs.getString("status"), rs.getBigDecimal("opening_balance")) : null);
        if (s == null) {
            throw BusinessException.badRequest("INVALID_REFERENCE", "supplierId", "Supplier not found");
        }
        if (requireActive && !"ACTIVE".equals(s.status())) {
            throw BusinessException.badRequest("INACTIVE_REFERENCE", "supplierId", "The supplier is inactive");
        }
        return s;
    }

    /**
     * INTRA when the store's GST state (its GSTIN, else its address) is the supplier's
     * state or the supplier has no state; INTER otherwise.
     */
    public String taxMode(AuthorizedContext storeCtx, String supplierState) {
        String storeState = jdbc.query("""
                        SELECT coalesce(substring(s.gstin FROM 1 FOR 2), s.state_code) AS state FROM stores s
                        WHERE s.id = :id""",
                Map.of("id", storeCtx.storeId()), rs -> rs.next() ? rs.getString("state") : null);
        if (supplierState == null || storeState == null || supplierState.equals(storeState)) {
            return "INTRA";
        }
        return "INTER";
    }

    /**
     * Whether the store can claim the GST it pays on purchases as input tax credit: only REGULAR stores.
     * COMPOSITION and UNREGISTERED stores carry that GST in the stock cost.
     */
    public boolean claimsInputTaxCredit(AuthorizedContext storeCtx) {
        String scheme = jdbc.query("SELECT gst_scheme FROM stores WHERE id = :id", Map.of("id", storeCtx.storeId()),
                rs -> rs.next() ? rs.getString("gst_scheme") : "REGULAR");
        return "REGULAR".equals(scheme);
    }

    /** Writes one supplier ledger entry (credit increases the payable, debit reduces it). */
    public void ledger(AuthorizedContext ctx, UUID storeId, UUID supplierId, LocalDate date, String entryType,
                       BigDecimal debit, BigDecimal credit, String referenceType, UUID referenceId, String referenceNo,
                       String narration) {
        if (debit.signum() == 0 && credit.signum() == 0) {
            return;
        }
        jdbc.update("""
                        INSERT INTO supplier_ledger_entries (tenant_id, organization_id, store_id, supplier_id, entry_date,
                            entry_type, debit, credit, reference_type, reference_id, reference_no, narration, created_by)
                        VALUES (:tenantId, :orgId, :storeId, :supplierId, :date, :type, :debit, :credit, :refType,
                            :refId, :refNo, :narration, :userId)""",
                new MapSqlParameterSource().addValue("tenantId", ctx.tenantId()).addValue("orgId", ctx.organizationId())
                        .addValue("storeId", storeId).addValue("supplierId", supplierId).addValue("date", date)
                        .addValue("type", entryType).addValue("debit", debit).addValue("credit", credit)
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

    public static void checkVersion(long current, Long requested, String type, UUID id) {
        if (requested == null || requested != current) {
            throw new ObjectOptimisticLockingFailureException(type, id);
        }
    }

    public static BusinessException invalidStatus(String what, String number, String status) {
        return BusinessException.conflict("INVALID_STATUS",
                what + " " + number + " is " + status.toLowerCase().replace('_', ' '));
    }

    public static Instant instant(ResultSet rs, String column) throws SQLException {
        var ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }

    public static BigDecimal zeroIfNull(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
