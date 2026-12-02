package com.finsure.pharmacy.purchase.payment;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.api.ApiError;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.inventory.InventorySupport;
import com.finsure.pharmacy.purchase.PurchaseSupport;
import com.finsure.pharmacy.purchase.PurchaseSupport.SupplierRow;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.AllocationDto;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.AllocationRequest;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.PaymentDto;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.PaymentRequest;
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
import static com.finsure.pharmacy.purchase.PurchaseSupport.instant;

/**
 * Payments to suppliers, recorded at a store and posted at once. Allocations settle posted
 * invoices of the supplier (any store of the organization); an unallocated remainder is an
 * advance. A payment is never edited: cancelling it releases its allocations and writes a
 * reversing ledger entry.
 */
@Service
@RequiredArgsConstructor
public class SupplierPaymentService {

    static final String REFERENCE_TYPE = "SUPPLIER_PAYMENT";

    private final PurchaseSupport support;
    private final NamedParameterJdbcTemplate jdbc;

    private InventorySupport inv() {
        return support.inventory();
    }

    @Transactional(readOnly = true)
    public PageResponse<PaymentDto> list(UUID supplierId, String status, String query, UUID storeId, int page, int size) {
        AuthorizedContext header = inv().headerContext();
        Set<UUID> stores = inv().storesWith(header, PurchaseSupport.VIEW, storeId);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", header.organizationId()).addValue("stores", stores)
                .addValue("supplierId", supplierId, Types.OTHER).addValue("status", text(status), Types.VARCHAR)
                .addValue("q", MasterDataSupport.like(query), Types.VARCHAR)
                .addValue("limit", safeSize).addValue("offset", (long) safePage * safeSize);
        String from = """
                 FROM supplier_payments p JOIN suppliers su ON su.id = p.supplier_id
                WHERE p.organization_id = :orgId AND p.store_id IN (:stores)
                  AND (CAST(:supplierId AS uuid) IS NULL OR p.supplier_id = CAST(:supplierId AS uuid))
                  AND (CAST(:status AS varchar) IS NULL OR p.status = CAST(:status AS varchar))
                  AND (CAST(:q AS varchar) IS NULL OR lower(p.payment_no) LIKE CAST(:q AS varchar)
                       OR lower(su.name) LIKE CAST(:q AS varchar) OR lower(coalesce(p.reference, '')) LIKE CAST(:q AS varchar))
                """;
        Long total = jdbc.queryForObject("SELECT count(*) " + from, params, Long.class);
        List<UUID> ids = jdbc.queryForList("SELECT p.id " + from + " ORDER BY p.created_at DESC LIMIT :limit OFFSET :offset",
                params, UUID.class);
        List<PaymentDto> items = new ArrayList<>();
        for (UUID id : ids) {
            items.add(toDto(header, id));
        }
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public PaymentDto get(UUID id) {
        AuthorizedContext header = inv().headerContext();
        UUID storeId = storeOf(header, id);
        if (header.storeId() != null && !header.storeId().equals(storeId)) {
            throw BusinessException.notFound("Payment");
        }
        if (!inv().can(inv().storeContext(header, storeId), PurchaseSupport.VIEW)) {
            throw BusinessException.notFound("Payment");
        }
        return toDto(header, id);
    }

    @Transactional
    public PaymentDto create(PaymentRequest r) {
        AuthorizedContext ctx = inv().requireStoreHeader(PurchaseSupport.PAYMENT_MANAGE);
        LocalDate today = inv().today(ctx);
        LocalDate date = r.paymentDate() == null ? today : r.paymentDate();
        if (date.isAfter(today)) {
            throw BusinessException.badRequest("INVALID_DATE", "paymentDate", "The payment date can't be in the future");
        }
        SupplierRow supplier = support.supplier(ctx, r.supplierId(), false);
        String reference = text(r.reference());
        if (!"CASH".equals(r.mode()) && reference == null) {
            throw BusinessException.badRequest("REFERENCE_REQUIRED", "reference",
                    "Enter the cheque, UTR or transaction number");
        }
        List<AllocationRequest> allocations = r.allocations() == null ? List.of() : r.allocations();
        BigDecimal allocated = allocations.stream().map(AllocationRequest::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (allocated.compareTo(r.amount()) > 0) {
            throw BusinessException.badRequest("ALLOCATION_EXCEEDS_PAYMENT", "amount",
                    "The allocations (" + allocated + ") exceed the payment amount");
        }
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < allocations.size(); i++) {
            if (!seen.add(allocations.get(i).invoiceId())) {
                throw BusinessException.badRequest("DUPLICATE_LINE", "allocations." + i + ".invoiceId",
                        "This invoice is listed twice");
            }
        }
        // Lock the invoices in id order and check what is still outstanding.
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < allocations.size(); i++) {
            order.add(i);
        }
        order.sort(Comparator.comparing(i -> allocations.get(i).invoiceId().toString()));
        for (int i : order) {
            AllocationRequest a = allocations.get(i);
            Map<String, Object> inv = jdbc.query("""
                            SELECT supplier_id, status, doc_no, net_amount - paid_amount - returned_amount AS outstanding
                            FROM purchase_invoices WHERE id = :id AND organization_id = :orgId FOR UPDATE""",
                    Map.of("id", a.invoiceId(), "orgId", ctx.organizationId()),
                    rs -> rs.next() ? Map.of("supplier", rs.getObject("supplier_id", UUID.class),
                            "status", rs.getString("status"), "docNo", rs.getString("doc_no"),
                            "outstanding", rs.getBigDecimal("outstanding")) : null);
            String f = "allocations." + i + ".";
            if (inv == null || !r.supplierId().equals(inv.get("supplier")) || !"POSTED".equals(inv.get("status"))) {
                throw BusinessException.badRequest("INVALID_REFERENCE", f + "invoiceId",
                        "Posted invoice of this supplier not found");
            }
            BigDecimal outstanding = (BigDecimal) inv.get("outstanding");
            if (a.amount().compareTo(outstanding) > 0) {
                String message = "Only " + outstanding.max(BigDecimal.ZERO) + " is outstanding on " + inv.get("docNo");
                throw new BusinessException(HttpStatus.BAD_REQUEST, "ALLOCATION_EXCEEDS_OUTSTANDING", message,
                        List.of(new ApiError.FieldError(f + "amount", message)));
            }
        }

        UUID id = UUID.randomUUID();
        String no = inv().nextNumber(ctx, "SUPPLIER_PAYMENT", "purchase.payment_prefix", today);
        jdbc.update("""
                        INSERT INTO supplier_payments (id, tenant_id, organization_id, store_id, supplier_id, payment_no,
                            payment_date, mode, reference, amount, remarks, created_by, updated_by)
                        VALUES (:id, :tenantId, :orgId, :storeId, :supplierId, :no, :date, :mode, :reference, :amount,
                            :remarks, :userId, :userId)""",
                new MapSqlParameterSource().addValue("id", id).addValue("tenantId", ctx.tenantId())
                        .addValue("orgId", ctx.organizationId()).addValue("storeId", ctx.storeId())
                        .addValue("supplierId", r.supplierId()).addValue("no", no).addValue("date", date)
                        .addValue("mode", r.mode()).addValue("reference", reference, Types.VARCHAR)
                        .addValue("amount", r.amount()).addValue("remarks", text(r.remarks()), Types.VARCHAR)
                        .addValue("userId", ctx.userId()));
        for (AllocationRequest a : allocations) {
            jdbc.update("""
                            INSERT INTO supplier_payment_allocations (payment_id, organization_id, invoice_id, amount)
                            VALUES (:paymentId, :orgId, :invoiceId, :amount)""",
                    Map.of("paymentId", id, "orgId", ctx.organizationId(), "invoiceId", a.invoiceId(), "amount", a.amount()));
            jdbc.update("""
                            UPDATE purchase_invoices SET paid_amount = paid_amount + :amount, updated_at = now(),
                                   version = version + 1 WHERE id = :id""",
                    Map.of("amount", a.amount(), "id", a.invoiceId()));
        }
        support.ledger(ctx, ctx.storeId(), r.supplierId(), date, "PAYMENT", r.amount(), BigDecimal.ZERO, REFERENCE_TYPE,
                id, no, humanMode(r.mode()) + (reference == null ? "" : " " + reference));
        support.audit(ctx, ctx.storeId(), "supplier_payment", id, "SUPPLIER_PAYMENT_POSTED",
                Map.of("paymentNo", no, "supplier", supplier.name(), "amount", r.amount()));
        return toDto(ctx, id);
    }

    @Transactional
    public PaymentDto cancel(UUID id, Long version, String reason) {
        AuthorizedContext header = inv().headerContext();
        Map<String, Object> p = jdbc.query("""
                        SELECT store_id, supplier_id, payment_no, status, amount, version FROM supplier_payments
                        WHERE id = :id AND organization_id = :orgId FOR UPDATE""",
                Map.of("id", id, "orgId", header.organizationId()),
                rs -> rs.next() ? Map.of("store", rs.getObject("store_id", UUID.class),
                        "supplier", rs.getObject("supplier_id", UUID.class), "no", rs.getString("payment_no"),
                        "status", rs.getString("status"), "amount", rs.getBigDecimal("amount"),
                        "version", rs.getLong("version")) : null);
        if (p == null) {
            throw BusinessException.notFound("Payment");
        }
        UUID storeId = (UUID) p.get("store");
        AuthorizedContext ctx = inv().requireAtStore(header, storeId, PurchaseSupport.PAYMENT_MANAGE);
        if (!"POSTED".equals(p.get("status"))) {
            throw PurchaseSupport.invalidStatus("Payment", (String) p.get("no"), (String) p.get("status"));
        }
        PurchaseSupport.checkVersion((Long) p.get("version"), version, "supplier_payment", id);
        List<Map<String, Object>> allocations = jdbc.queryForList("""
                        SELECT invoice_id, amount FROM supplier_payment_allocations WHERE payment_id = :id
                        ORDER BY invoice_id""", Map.of("id", id));
        for (Map<String, Object> a : allocations) {
            jdbc.queryForObject("SELECT id FROM purchase_invoices WHERE id = :id FOR UPDATE",
                    Map.of("id", a.get("invoice_id")), UUID.class);
            jdbc.update("""
                            UPDATE purchase_invoices SET paid_amount = paid_amount - :amount, updated_at = now(),
                                   version = version + 1 WHERE id = :id""",
                    Map.of("amount", a.get("amount"), "id", a.get("invoice_id")));
        }
        jdbc.update("""
                        UPDATE supplier_payments SET status = 'CANCELLED', cancel_reason = :reason, cancelled_by = :userId,
                               cancelled_at = now(), updated_at = now(), updated_by = :userId, version = version + 1
                        WHERE id = :id""",
                Map.of("id", id, "reason", reason.trim(), "userId", ctx.userId()));
        support.ledger(ctx, storeId, (UUID) p.get("supplier"), inv().today(ctx), "PAYMENT_CANCELLED", BigDecimal.ZERO,
                (BigDecimal) p.get("amount"), REFERENCE_TYPE, id, (String) p.get("no"), "Cancelled: " + reason.trim());
        support.audit(ctx, storeId, "supplier_payment", id, "SUPPLIER_PAYMENT_CANCELLED",
                Map.of("paymentNo", p.get("no"), "reason", reason.trim()));
        return toDto(ctx, id);
    }

    private static String humanMode(String mode) {
        return switch (mode) {
            case "BANK_TRANSFER" -> "Bank transfer";
            case "UPI" -> "UPI";
            case "CHEQUE" -> "Cheque";
            case "CARD" -> "Card";
            default -> "Cash";
        };
    }

    private UUID storeOf(AuthorizedContext header, UUID id) {
        UUID storeId = jdbc.query("SELECT store_id FROM supplier_payments WHERE id = :id AND organization_id = :orgId",
                Map.of("id", id, "orgId", header.organizationId()),
                rs -> rs.next() ? rs.getObject("store_id", UUID.class) : null);
        if (storeId == null) {
            throw BusinessException.notFound("Payment");
        }
        return storeId;
    }

    private PaymentDto toDto(AuthorizedContext header, UUID id) {
        List<AllocationDto> allocations = jdbc.query("""
                        SELECT a.invoice_id, i.doc_no, i.supplier_invoice_no, a.amount
                        FROM supplier_payment_allocations a JOIN purchase_invoices i ON i.id = a.invoice_id
                        WHERE a.payment_id = :id ORDER BY i.doc_no""",
                Map.of("id", id), (rs, i) -> new AllocationDto(rs.getObject("invoice_id", UUID.class),
                        rs.getString("doc_no"), rs.getString("supplier_invoice_no"), rs.getBigDecimal("amount")));
        BigDecimal allocated = allocations.stream().map(AllocationDto::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return jdbc.query("""
                        SELECT p.*, s.name AS store_name, su.name AS supplier_name, uc.full_name AS created_name
                        FROM supplier_payments p
                        JOIN stores s ON s.id = p.store_id
                        JOIN suppliers su ON su.id = p.supplier_id
                        LEFT JOIN user_profiles uc ON uc.user_id = p.created_by
                        WHERE p.id = :id""",
                Map.of("id", id), rs -> {
                    rs.next();
                    UUID storeId = rs.getObject("store_id", UUID.class);
                    boolean posted = "POSTED".equals(rs.getString("status"));
                    boolean canCancel = posted && inv().can(InventorySupport.withStore(header, storeId),
                            PurchaseSupport.PAYMENT_MANAGE);
                    BigDecimal amount = rs.getBigDecimal("amount");
                    return new PaymentDto(id, rs.getString("payment_no"), rs.getObject("payment_date", LocalDate.class),
                            rs.getString("mode"), rs.getString("reference"), amount, allocated,
                            amount.subtract(allocated), rs.getString("status"), storeId, rs.getString("store_name"),
                            rs.getObject("supplier_id", UUID.class), rs.getString("supplier_name"),
                            rs.getString("remarks"), rs.getString("cancel_reason"), rs.getString("created_name"),
                            instant(rs, "created_at"), instant(rs, "cancelled_at"), allocations, canCancel,
                            rs.getLong("version"));
                });
    }
}
