package com.finsure.pharmacy.sales.returns;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.api.ApiError;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.inventory.InventorySupport;
import com.finsure.pharmacy.inventory.stock.MovementType;
import com.finsure.pharmacy.inventory.stock.StockLedgerService;
import com.finsure.pharmacy.inventory.stock.StockPosting;
import com.finsure.pharmacy.sales.SalesMath;
import com.finsure.pharmacy.sales.SalesMath.LineAmounts;
import com.finsure.pharmacy.sales.SalesMath.Totals;
import com.finsure.pharmacy.sales.SalesSupport;
import com.finsure.pharmacy.sales.dto.SalesDtos.ReturnDto;
import com.finsure.pharmacy.sales.dto.SalesDtos.ReturnLineDto;
import com.finsure.pharmacy.sales.dto.SalesDtos.ReturnLineRequest;
import com.finsure.pharmacy.sales.dto.SalesDtos.ReturnRequest;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.finsure.pharmacy.common.MasterDataSupport.text;
import static com.finsure.pharmacy.sales.SalesSupport.instant;

/**
 * Sales returns (credit notes), posted at once: goods go back to the batch they were sold from
 * (SALE_RETURN), valued at their share of the sold line. The refund is paid out (cash, UPI, card,
 * bank) or, for a customer, given as a credit note that first settles this invoice's credit.
 */
@Service
@RequiredArgsConstructor
public class SalesReturnService {

    static final String REFERENCE_TYPE = "SALES_RETURN";

    private final SalesSupport support;
    private final StockLedgerService ledger;
    private final NamedParameterJdbcTemplate jdbc;

    private InventorySupport inv() {
        return support.inventory();
    }

    @Transactional
    public ReturnDto create(ReturnRequest r) {
        AuthorizedContext ctx = inv().requireStoreHeader(SalesSupport.RETURN);
        LocalDate today = inv().today(ctx);
        Map<String, Object> invoice = jdbc.query("""
                        SELECT store_id, customer_id, invoice_no, invoice_date, credit_amount, received_amount,
                               credited_amount
                        FROM sales_invoices WHERE id = :id AND organization_id = :orgId FOR UPDATE""",
                Map.of("id", r.invoiceId(), "orgId", ctx.organizationId()), rs -> {
                    if (!rs.next()) {
                        return null;
                    }
                    Map<String, Object> m = new HashMap<>();
                    m.put("store", rs.getObject("store_id", UUID.class));
                    m.put("customer", rs.getObject("customer_id", UUID.class));
                    m.put("no", rs.getString("invoice_no"));
                    m.put("date", rs.getObject("invoice_date", LocalDate.class));
                    m.put("outstanding", rs.getBigDecimal("credit_amount").subtract(rs.getBigDecimal("received_amount"))
                            .subtract(rs.getBigDecimal("credited_amount")));
                    return m;
                });
        if (invoice == null || !ctx.storeId().equals(invoice.get("store"))) {
            throw BusinessException.badRequest("INVALID_REFERENCE", "invoiceId", "Sales invoice not found in this store");
        }
        int window = Integer.parseInt(support.config(ctx, "billing.return_window_days"));
        if (((LocalDate) invoice.get("date")).plusDays(window).isBefore(today)) {
            throw BusinessException.badRequest("RETURN_WINDOW_PASSED", "invoiceId",
                    "Goods can be taken back within " + window + " days of the sale");
        }
        UUID customerId = (UUID) invoice.get("customer");
        if ("CREDIT_NOTE".equals(r.refundMode()) && customerId == null) {
            throw BusinessException.badRequest("CUSTOMER_REQUIRED", "refundMode",
                    "A credit note needs a customer on the invoice; refund the amount instead");
        }

        record Computed(UUID invoiceLineId, UUID productId, UUID batchId, BigDecimal quantity, LineAmounts amounts) {
        }
        List<Computed> lines = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < r.lines().size(); i++) {
            ReturnLineRequest req = r.lines().get(i);
            String f = "lines." + i + ".";
            if (!seen.add(req.invoiceLineId())) {
                throw BusinessException.badRequest("DUPLICATE_LINE", f + "invoiceLineId", "This line is listed twice");
            }
            Map<String, Object> l = jdbc.query("""
                            SELECT * FROM sales_invoice_lines WHERE id = :id AND invoice_id = :invoiceId FOR UPDATE""",
                    Map.of("id", req.invoiceLineId(), "invoiceId", r.invoiceId()), rs -> {
                        if (!rs.next()) {
                            return null;
                        }
                        Map<String, Object> m = new HashMap<>();
                        m.put("product", rs.getObject("product_id", UUID.class));
                        m.put("batch", rs.getObject("batch_id", UUID.class));
                        m.put("qty", rs.getBigDecimal("quantity"));
                        m.put("returned", rs.getBigDecimal("returned_quantity"));
                        m.put("amounts", new LineAmounts(rs.getBigDecimal("gross_amount"),
                                rs.getBigDecimal("discount_amount"), rs.getBigDecimal("taxable_amount"),
                                rs.getBigDecimal("cgst_amount"), rs.getBigDecimal("sgst_amount"),
                                rs.getBigDecimal("igst_amount"), rs.getBigDecimal("cess_amount"),
                                rs.getBigDecimal("line_total")));
                        return m;
                    });
            if (l == null) {
                throw BusinessException.badRequest("INVALID_REFERENCE", f + "invoiceLineId", "Line not found on the invoice");
            }
            BigDecimal sold = (BigDecimal) l.get("qty");
            BigDecimal returnable = sold.subtract((BigDecimal) l.get("returned"));
            if (req.quantity().compareTo(returnable) > 0) {
                String message = "Only " + returnable.stripTrailingZeros().toPlainString() + " can still be returned";
                throw new BusinessException(HttpStatus.CONFLICT, "RETURN_EXCEEDS_INVOICE", message,
                        List.of(new ApiError.FieldError(f + "quantity", message)));
            }
            if (req.quantity().stripTrailingZeros().scale() > 0) {
                throw BusinessException.badRequest("QUANTITY_NOT_WHOLE", f + "quantity", "Return whole packs");
            }
            lines.add(new Computed(req.invoiceLineId(), (UUID) l.get("product"), (UUID) l.get("batch"), req.quantity(),
                    SalesMath.share((LineAmounts) l.get("amounts"), sold, req.quantity())));
        }
        Totals totals = SalesMath.totals(lines.stream().map(Computed::amounts).toList(),
                support.config(ctx, "billing.round_off_rule"));

        UUID id = UUID.randomUUID();
        String no = inv().nextNumber(ctx, "SALES_CREDIT_NOTE", "billing.credit_note_prefix", today);
        jdbc.update("""
                        INSERT INTO sales_returns (id, tenant_id, organization_id, store_id, invoice_id, customer_id,
                            credit_note_no, return_date, refund_mode, refund_reference, reason, taxable_amount, cgst_amount,
                            sgst_amount, igst_amount, cess_amount, round_off, net_amount, created_by)
                        VALUES (:id, :tenantId, :orgId, :storeId, :invoiceId, :customerId, :no, :today, :mode, :reference,
                            :reason, :taxable, :cgst, :sgst, :igst, :cess, :roundOff, :net, :userId)""",
                new MapSqlParameterSource().addValue("id", id).addValue("tenantId", ctx.tenantId())
                        .addValue("orgId", ctx.organizationId()).addValue("storeId", ctx.storeId())
                        .addValue("invoiceId", r.invoiceId()).addValue("customerId", customerId, Types.OTHER)
                        .addValue("no", no).addValue("today", today).addValue("mode", r.refundMode())
                        .addValue("reference", text(r.refundReference()), Types.VARCHAR)
                        .addValue("reason", text(r.reason()), Types.VARCHAR).addValue("taxable", totals.taxable())
                        .addValue("cgst", totals.cgst()).addValue("sgst", totals.sgst()).addValue("igst", totals.igst())
                        .addValue("cess", totals.cess()).addValue("roundOff", totals.roundOff())
                        .addValue("net", totals.net()).addValue("userId", ctx.userId()));
        List<StockPosting.Line> stock = new ArrayList<>();
        int lineNo = 1;
        for (Computed c : lines) {
            UUID lineId = UUID.randomUUID();
            LineAmounts a = c.amounts();
            jdbc.update("""
                            INSERT INTO sales_return_lines (id, return_id, organization_id, line_no, invoice_line_id,
                                product_id, batch_id, quantity, taxable_amount, cgst_amount, sgst_amount, igst_amount,
                                cess_amount, line_total)
                            VALUES (:id, :returnId, :orgId, :no, :lineId, :productId, :batchId, :qty, :taxable, :cgst,
                                :sgst, :igst, :cess, :total)""",
                    new MapSqlParameterSource().addValue("id", lineId).addValue("returnId", id)
                            .addValue("orgId", ctx.organizationId()).addValue("no", lineNo++)
                            .addValue("lineId", c.invoiceLineId()).addValue("productId", c.productId())
                            .addValue("batchId", c.batchId()).addValue("qty", c.quantity())
                            .addValue("taxable", a.taxable()).addValue("cgst", a.cgst()).addValue("sgst", a.sgst())
                            .addValue("igst", a.igst()).addValue("cess", a.cess()).addValue("total", a.total()));
            jdbc.update("UPDATE sales_invoice_lines SET returned_quantity = returned_quantity + :qty WHERE id = :id",
                    Map.of("qty", c.quantity(), "id", c.invoiceLineId()));
            stock.add(StockPosting.Line.change(ctx.storeId(), c.batchId(), c.quantity(), MovementType.SALE_RETURN,
                    lineId, "Return " + no + " of " + invoice.get("no")));
        }
        ledger.post(new StockPosting(ctx.tenantId(), ctx.organizationId(), ctx.userId(), REFERENCE_TYPE, id, no, today,
                stock));
        BigDecimal applied = BigDecimal.ZERO;
        if ("CREDIT_NOTE".equals(r.refundMode())) {
            applied = totals.net().min(((BigDecimal) invoice.get("outstanding")).max(BigDecimal.ZERO));
            support.ledger(ctx, ctx.storeId(), customerId, today, "CREDIT_NOTE", BigDecimal.ZERO, totals.net(),
                    REFERENCE_TYPE, id, no, "Credit note against " + invoice.get("no"));
        }
        jdbc.update("""
                        UPDATE sales_invoices SET returned_amount = returned_amount + :net,
                               credited_amount = credited_amount + :applied, updated_at = now(), version = version + 1
                        WHERE id = :id""",
                Map.of("net", totals.net(), "applied", applied, "id", r.invoiceId()));
        support.audit(ctx, ctx.storeId(), "sales_return", id, "SALES_RETURN_POSTED",
                Map.of("creditNoteNo", no, "invoiceNo", invoice.get("no"), "netAmount", totals.net(),
                        "refundMode", r.refundMode()));
        return toDto(id);
    }

    @Transactional(readOnly = true)
    public PageResponse<ReturnDto> list(String query, UUID invoiceId, UUID storeId, int page, int size) {
        AuthorizedContext header = inv().headerContext();
        Set<UUID> stores = inv().storesWith(header, SalesSupport.VIEW, storeId);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", header.organizationId()).addValue("stores", stores)
                .addValue("invoiceId", invoiceId, Types.OTHER).addValue("q", MasterDataSupport.like(query), Types.VARCHAR)
                .addValue("limit", safeSize).addValue("offset", (long) safePage * safeSize);
        String from = """
                 FROM sales_returns r JOIN sales_invoices i ON i.id = r.invoice_id
                WHERE r.organization_id = :orgId AND r.store_id IN (:stores)
                  AND (CAST(:invoiceId AS uuid) IS NULL OR r.invoice_id = CAST(:invoiceId AS uuid))
                  AND (CAST(:q AS varchar) IS NULL OR lower(r.credit_note_no) LIKE CAST(:q AS varchar)
                       OR lower(i.invoice_no) LIKE CAST(:q AS varchar)
                       OR lower(coalesce(i.customer_name, '')) LIKE CAST(:q AS varchar))
                """;
        Long total = jdbc.queryForObject("SELECT count(*) " + from, params, Long.class);
        List<UUID> ids = jdbc.queryForList("SELECT r.id " + from + " ORDER BY r.created_at DESC LIMIT :limit OFFSET :offset",
                params, UUID.class);
        List<ReturnDto> items = ids.stream().map(this::toDto).toList();
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public ReturnDto get(UUID id) {
        AuthorizedContext header = inv().headerContext();
        UUID storeId = jdbc.query("SELECT store_id FROM sales_returns WHERE id = :id AND organization_id = :orgId",
                Map.of("id", id, "orgId", header.organizationId()), rs -> rs.next() ? rs.getObject(1, UUID.class) : null);
        if (storeId == null || (header.storeId() != null && !header.storeId().equals(storeId))
                || !inv().can(inv().storeContext(header, storeId), SalesSupport.VIEW)) {
            throw BusinessException.notFound("Sales return");
        }
        return toDto(id);
    }

    private ReturnDto toDto(UUID id) {
        List<ReturnLineDto> lines = jdbc.query("""
                        SELECT rl.*, p.name AS product_name, p.strength, b.batch_no
                        FROM sales_return_lines rl JOIN products p ON p.id = rl.product_id
                        JOIN stock_batches b ON b.id = rl.batch_id
                        WHERE rl.return_id = :id ORDER BY rl.line_no""",
                Map.of("id", id), (rs, i) -> new ReturnLineDto(rs.getObject("id", UUID.class), rs.getInt("line_no"),
                        rs.getObject("invoice_line_id", UUID.class), rs.getObject("product_id", UUID.class),
                        rs.getString("product_name"), rs.getString("strength"), rs.getObject("batch_id", UUID.class),
                        rs.getString("batch_no"), rs.getBigDecimal("quantity"), rs.getBigDecimal("taxable_amount"),
                        rs.getBigDecimal("cgst_amount"), rs.getBigDecimal("sgst_amount"),
                        rs.getBigDecimal("igst_amount"), rs.getBigDecimal("cess_amount"), rs.getBigDecimal("line_total")));
        return jdbc.query("""
                        SELECT r.*, s.name AS store_name, i.invoice_no, i.customer_name, up.full_name AS created_name
                        FROM sales_returns r JOIN stores s ON s.id = r.store_id JOIN sales_invoices i ON i.id = r.invoice_id
                        LEFT JOIN user_profiles up ON up.user_id = r.created_by WHERE r.id = :id""",
                Map.of("id", id), rs -> {
                    rs.next();
                    return new ReturnDto(id, rs.getString("credit_note_no"), rs.getObject("return_date", LocalDate.class),
                            instant(rs, "created_at"), rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                            rs.getObject("invoice_id", UUID.class), rs.getString("invoice_no"),
                            rs.getObject("customer_id", UUID.class), rs.getString("customer_name"),
                            rs.getString("refund_mode"), rs.getString("refund_reference"), rs.getString("reason"),
                            rs.getBigDecimal("taxable_amount"), rs.getBigDecimal("cgst_amount"),
                            rs.getBigDecimal("sgst_amount"), rs.getBigDecimal("igst_amount"),
                            rs.getBigDecimal("cess_amount"), rs.getBigDecimal("round_off"),
                            rs.getBigDecimal("net_amount"), rs.getString("created_name"), lines);
                });
    }
}
