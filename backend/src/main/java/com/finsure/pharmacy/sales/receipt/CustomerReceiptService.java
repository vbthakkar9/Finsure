package com.finsure.pharmacy.sales.receipt;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.api.ApiError;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.inventory.InventorySupport;
import com.finsure.pharmacy.purchase.PurchaseSupport;
import com.finsure.pharmacy.sales.SalesSupport;
import com.finsure.pharmacy.sales.SalesSupport.CustomerRow;
import com.finsure.pharmacy.sales.dto.SalesDtos.AllocationDto;
import com.finsure.pharmacy.sales.dto.SalesDtos.AllocationRequest;
import com.finsure.pharmacy.sales.dto.SalesDtos.ReceiptDto;
import com.finsure.pharmacy.sales.dto.SalesDtos.ReceiptRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.finsure.pharmacy.common.MasterDataSupport.text;
import static com.finsure.pharmacy.sales.SalesSupport.instant;

/**
 * Payments received from customers against credit sales, recorded at a store and posted at once.
 * Allocations settle credit invoices (any store of the organization); the remainder is an
 * advance. Cancelling releases the allocations and writes a reversing ledger entry.
 */
@Service
@RequiredArgsConstructor
public class CustomerReceiptService {

    static final String REFERENCE_TYPE = "CUSTOMER_RECEIPT";

    private final SalesSupport support;
    private final NamedParameterJdbcTemplate jdbc;

    private InventorySupport inv() {
        return support.inventory();
    }

    @Transactional(readOnly = true)
    public PageResponse<ReceiptDto> list(UUID customerId, String status, String query, UUID storeId, int page, int size) {
        AuthorizedContext header = inv().headerContext();
        Set<UUID> stores = inv().storesWith(header, SalesSupport.VIEW, storeId);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", header.organizationId()).addValue("stores", stores)
                .addValue("customerId", customerId, Types.OTHER).addValue("status", text(status), Types.VARCHAR)
                .addValue("q", MasterDataSupport.like(query), Types.VARCHAR)
                .addValue("limit", safeSize).addValue("offset", (long) safePage * safeSize);
        String from = """
                 FROM customer_receipts r JOIN customers c ON c.id = r.customer_id
                WHERE r.organization_id = :orgId AND r.store_id IN (:stores)
                  AND (CAST(:customerId AS uuid) IS NULL OR r.customer_id = CAST(:customerId AS uuid))
                  AND (CAST(:status AS varchar) IS NULL OR r.status = CAST(:status AS varchar))
                  AND (CAST(:q AS varchar) IS NULL OR lower(r.receipt_no) LIKE CAST(:q AS varchar)
                       OR lower(c.name) LIKE CAST(:q AS varchar) OR lower(coalesce(r.reference, '')) LIKE CAST(:q AS varchar))
                """;
        Long total = jdbc.queryForObject("SELECT count(*) " + from, params, Long.class);
        List<UUID> ids = jdbc.queryForList("SELECT r.id " + from + " ORDER BY r.created_at DESC LIMIT :limit OFFSET :offset",
                params, UUID.class);
        List<ReceiptDto> items = ids.stream().map(id -> toDto(header, id)).toList();
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    @Transactional
    public ReceiptDto create(ReceiptRequest r) {
        AuthorizedContext ctx = inv().requireStoreHeader(SalesSupport.RECEIPT_MANAGE);
        LocalDate today = inv().today(ctx);
        LocalDate date = r.receiptDate() == null ? today : r.receiptDate();
        if (date.isAfter(today)) {
            throw BusinessException.badRequest("INVALID_DATE", "receiptDate", "The receipt date can't be in the future");
        }
        CustomerRow customer = support.customer(ctx, r.customerId(), true);
        String reference = text(r.reference());
        if (!"CASH".equals(r.mode()) && reference == null) {
            throw BusinessException.badRequest("REFERENCE_REQUIRED", "reference", "Enter the cheque, UTR or transaction number");
        }
        List<AllocationRequest> allocations = r.allocations() == null ? List.of() : r.allocations();
        BigDecimal allocated = allocations.stream().map(AllocationRequest::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (allocated.compareTo(r.amount()) > 0) {
            throw BusinessException.badRequest("ALLOCATION_EXCEEDS_PAYMENT", "amount",
                    "The allocations (" + allocated + ") exceed the amount received");
        }
        Set<UUID> seen = new HashSet<>();
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < allocations.size(); i++) {
            if (!seen.add(allocations.get(i).invoiceId())) {
                throw BusinessException.badRequest("DUPLICATE_LINE", "allocations." + i + ".invoiceId", "This invoice is listed twice");
            }
            order.add(i);
        }
        order.sort(Comparator.comparing(i -> allocations.get(i).invoiceId().toString()));
        for (int i : order) {
            AllocationRequest a = allocations.get(i);
            Map<String, Object> invRow = jdbc.query("""
                            SELECT customer_id, invoice_no, credit_amount - received_amount - credited_amount AS outstanding
                            FROM sales_invoices WHERE id = :id AND organization_id = :orgId FOR UPDATE""",
                    Map.of("id", a.invoiceId(), "orgId", ctx.organizationId()),
                    rs -> rs.next() ? Map.of("customer", rs.getObject("customer_id", UUID.class) == null ? UUID.randomUUID()
                            : rs.getObject("customer_id", UUID.class), "no", rs.getString("invoice_no"),
                            "outstanding", rs.getBigDecimal("outstanding")) : null);
            String f = "allocations." + i + ".";
            if (invRow == null || !r.customerId().equals(invRow.get("customer"))) {
                throw BusinessException.badRequest("INVALID_REFERENCE", f + "invoiceId", "Credit invoice of this customer not found");
            }
            BigDecimal outstanding = (BigDecimal) invRow.get("outstanding");
            if (a.amount().compareTo(outstanding) > 0) {
                String message = "Only " + outstanding.max(BigDecimal.ZERO) + " is outstanding on " + invRow.get("no");
                throw new BusinessException(HttpStatus.BAD_REQUEST, "ALLOCATION_EXCEEDS_OUTSTANDING", message,
                        List.of(new ApiError.FieldError(f + "amount", message)));
            }
        }
        UUID id = UUID.randomUUID();
        String no = inv().nextNumber(ctx, "CUSTOMER_RECEIPT", "billing.receipt_prefix", today);
        jdbc.update("""
                        INSERT INTO customer_receipts (id, tenant_id, organization_id, store_id, customer_id, receipt_no,
                            receipt_date, mode, reference, amount, remarks, created_by, updated_by)
                        VALUES (:id, :tenantId, :orgId, :storeId, :customerId, :no, :date, :mode, :reference, :amount,
                            :remarks, :userId, :userId)""",
                new MapSqlParameterSource().addValue("id", id).addValue("tenantId", ctx.tenantId())
                        .addValue("orgId", ctx.organizationId()).addValue("storeId", ctx.storeId())
                        .addValue("customerId", r.customerId()).addValue("no", no).addValue("date", date)
                        .addValue("mode", r.mode()).addValue("reference", reference, Types.VARCHAR)
                        .addValue("amount", r.amount()).addValue("remarks", text(r.remarks()), Types.VARCHAR)
                        .addValue("userId", ctx.userId()));
        for (AllocationRequest a : allocations) {
            jdbc.update("""
                            INSERT INTO customer_receipt_allocations (receipt_id, organization_id, invoice_id, amount)
                            VALUES (:receiptId, :orgId, :invoiceId, :amount)""",
                    Map.of("receiptId", id, "orgId", ctx.organizationId(), "invoiceId", a.invoiceId(), "amount", a.amount()));
            jdbc.update("""
                            UPDATE sales_invoices SET received_amount = received_amount + :amount, updated_at = now(),
                                   version = version + 1 WHERE id = :id""",
                    Map.of("amount", a.amount(), "id", a.invoiceId()));
        }
        support.ledger(ctx, ctx.storeId(), r.customerId(), date, "RECEIPT", BigDecimal.ZERO, r.amount(), REFERENCE_TYPE,
                id, no, r.mode() + (reference == null ? "" : " " + reference));
        support.audit(ctx, ctx.storeId(), "customer_receipt", id, "CUSTOMER_RECEIPT_POSTED",
                Map.of("receiptNo", no, "customer", customer.name(), "amount", r.amount()));
        return toDto(ctx, id);
    }

    @Transactional
    public ReceiptDto cancel(UUID id, Long version, String reason) {
        AuthorizedContext header = inv().headerContext();
        Map<String, Object> p = jdbc.query("""
                        SELECT store_id, customer_id, receipt_no, status, amount, version FROM customer_receipts
                        WHERE id = :id AND organization_id = :orgId FOR UPDATE""",
                Map.of("id", id, "orgId", header.organizationId()),
                rs -> rs.next() ? Map.of("store", rs.getObject("store_id", UUID.class),
                        "customer", rs.getObject("customer_id", UUID.class), "no", rs.getString("receipt_no"),
                        "status", rs.getString("status"), "amount", rs.getBigDecimal("amount"),
                        "version", rs.getLong("version")) : null);
        if (p == null) {
            throw BusinessException.notFound("Receipt");
        }
        UUID storeId = (UUID) p.get("store");
        AuthorizedContext ctx = inv().requireAtStore(header, storeId, SalesSupport.RECEIPT_MANAGE);
        if (!"POSTED".equals(p.get("status"))) {
            throw PurchaseSupport.invalidStatus("Receipt", (String) p.get("no"), (String) p.get("status"));
        }
        PurchaseSupport.checkVersion((Long) p.get("version"), version, "customer_receipt", id);
        for (Map<String, Object> a : jdbc.queryForList(
                "SELECT invoice_id, amount FROM customer_receipt_allocations WHERE receipt_id = :id ORDER BY invoice_id",
                Map.of("id", id))) {
            jdbc.update("""
                            UPDATE sales_invoices SET received_amount = received_amount - :amount, updated_at = now(),
                                   version = version + 1 WHERE id = :id""",
                    Map.of("amount", a.get("amount"), "id", a.get("invoice_id")));
        }
        jdbc.update("""
                        UPDATE customer_receipts SET status = 'CANCELLED', cancel_reason = :reason, cancelled_by = :userId,
                               cancelled_at = now(), updated_at = now(), updated_by = :userId, version = version + 1
                        WHERE id = :id""",
                Map.of("id", id, "reason", reason.trim(), "userId", ctx.userId()));
        support.ledger(ctx, storeId, (UUID) p.get("customer"), inv().today(ctx), "RECEIPT_CANCELLED",
                (BigDecimal) p.get("amount"), BigDecimal.ZERO, REFERENCE_TYPE, id, (String) p.get("no"),
                "Cancelled: " + reason.trim());
        support.audit(ctx, storeId, "customer_receipt", id, "CUSTOMER_RECEIPT_CANCELLED",
                Map.of("receiptNo", p.get("no"), "reason", reason.trim()));
        return toDto(ctx, id);
    }

    private ReceiptDto toDto(AuthorizedContext header, UUID id) {
        List<AllocationDto> allocations = jdbc.query("""
                        SELECT a.invoice_id, i.invoice_no, a.amount FROM customer_receipt_allocations a
                        JOIN sales_invoices i ON i.id = a.invoice_id WHERE a.receipt_id = :id ORDER BY i.invoice_no""",
                Map.of("id", id), (rs, i) -> new AllocationDto(rs.getObject("invoice_id", UUID.class),
                        rs.getString("invoice_no"), rs.getBigDecimal("amount")));
        BigDecimal allocated = allocations.stream().map(AllocationDto::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return jdbc.query("""
                        SELECT r.*, s.name AS store_name, c.name AS customer_name, uc.full_name AS created_name
                        FROM customer_receipts r JOIN stores s ON s.id = r.store_id JOIN customers c ON c.id = r.customer_id
                        LEFT JOIN user_profiles uc ON uc.user_id = r.created_by WHERE r.id = :id""",
                Map.of("id", id), rs -> {
                    rs.next();
                    UUID storeId = rs.getObject("store_id", UUID.class);
                    boolean canCancel = "POSTED".equals(rs.getString("status"))
                            && inv().can(InventorySupport.withStore(header, storeId), SalesSupport.RECEIPT_MANAGE);
                    BigDecimal amount = rs.getBigDecimal("amount");
                    return new ReceiptDto(id, rs.getString("receipt_no"), rs.getObject("receipt_date", LocalDate.class),
                            rs.getString("mode"), rs.getString("reference"), amount, allocated,
                            amount.subtract(allocated), rs.getString("status"), storeId, rs.getString("store_name"),
                            rs.getObject("customer_id", UUID.class), rs.getString("customer_name"),
                            rs.getString("remarks"), rs.getString("cancel_reason"), rs.getString("created_name"),
                            instant(rs, "created_at"), instant(rs, "cancelled_at"), allocations, canCancel,
                            rs.getLong("version"));
                });
    }
}
