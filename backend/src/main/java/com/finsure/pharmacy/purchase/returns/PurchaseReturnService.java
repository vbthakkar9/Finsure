package com.finsure.pharmacy.purchase.returns;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.inventory.InventorySupport;
import com.finsure.pharmacy.inventory.stock.MovementType;
import com.finsure.pharmacy.inventory.stock.StockLedgerService;
import com.finsure.pharmacy.inventory.stock.StockMath;
import com.finsure.pharmacy.inventory.stock.StockPosting;
import com.finsure.pharmacy.purchase.PurchaseMath;
import com.finsure.pharmacy.purchase.PurchaseMath.LineAmounts;
import com.finsure.pharmacy.purchase.PurchaseMath.Totals;
import com.finsure.pharmacy.purchase.PurchaseSupport;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.Actions;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.ReturnDto;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.ReturnLineDto;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.ReturnLineRequest;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.ReturnListItem;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.ReturnRequest;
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
import static com.finsure.pharmacy.purchase.PurchaseSupport.instant;

/**
 * Purchase returns (debit notes) against a posted invoice of the same store, within
 * {@code purchase.return_window_days}. A line returns goods of the invoice line's batch, valued at
 * the line's cost per pack, taxed at the line's rates. Posting reduces stock (PURCHASE_RETURN),
 * the invoice's returnable quantity and the payable.
 */
@Service
@RequiredArgsConstructor
public class PurchaseReturnService {

    static final String REFERENCE_TYPE = "PURCHASE_RETURN";

    private final PurchaseSupport support;
    private final StockLedgerService ledger;
    private final ConfigurationService configurationService;
    private final NamedParameterJdbcTemplate jdbc;

    private InventorySupport inv() {
        return support.inventory();
    }

    @Transactional(readOnly = true)
    public PageResponse<ReturnListItem> list(String status, UUID supplierId, UUID invoiceId, String query, UUID storeId,
                                             int page, int size) {
        AuthorizedContext header = inv().headerContext();
        Set<UUID> stores = inv().storesWith(header, PurchaseSupport.VIEW, storeId);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", header.organizationId()).addValue("stores", stores)
                .addValue("status", text(status), Types.VARCHAR).addValue("supplierId", supplierId, Types.OTHER)
                .addValue("invoiceId", invoiceId, Types.OTHER).addValue("q", MasterDataSupport.like(query), Types.VARCHAR)
                .addValue("limit", safeSize).addValue("offset", (long) safePage * safeSize);
        String from = """
                 FROM purchase_returns r
                 JOIN stores s ON s.id = r.store_id
                 JOIN suppliers su ON su.id = r.supplier_id
                 JOIN purchase_invoices i ON i.id = r.invoice_id
                WHERE r.organization_id = :orgId AND r.store_id IN (:stores)
                  AND (CAST(:status AS varchar) IS NULL OR r.status = CAST(:status AS varchar))
                  AND (CAST(:supplierId AS uuid) IS NULL OR r.supplier_id = CAST(:supplierId AS uuid))
                  AND (CAST(:invoiceId AS uuid) IS NULL OR r.invoice_id = CAST(:invoiceId AS uuid))
                  AND (CAST(:q AS varchar) IS NULL OR lower(r.doc_no) LIKE CAST(:q AS varchar)
                       OR lower(su.name) LIKE CAST(:q AS varchar) OR lower(i.supplier_invoice_no) LIKE CAST(:q AS varchar))
                """;
        Long total = jdbc.queryForObject("SELECT count(*) " + from, params, Long.class);
        List<ReturnListItem> items = jdbc.query("""
                        SELECT r.*, s.name AS store_name, su.name AS supplier_name, i.doc_no AS invoice_doc_no,
                               i.supplier_invoice_no
                        """ + from + " ORDER BY r.created_at DESC LIMIT :limit OFFSET :offset",
                params, (rs, i) -> new ReturnListItem(rs.getObject("id", UUID.class), rs.getString("doc_no"),
                        rs.getObject("return_date", LocalDate.class), rs.getString("status"),
                        rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                        rs.getObject("supplier_id", UUID.class), rs.getString("supplier_name"),
                        rs.getObject("invoice_id", UUID.class), rs.getString("invoice_doc_no"),
                        rs.getString("supplier_invoice_no"), rs.getBigDecimal("net_amount"), instant(rs, "created_at")));
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public ReturnDto get(UUID id) {
        AuthorizedContext header = inv().headerContext();
        Header h = load(header, id, false);
        if (header.storeId() != null && !header.storeId().equals(h.storeId)) {
            throw BusinessException.notFound("Purchase return");
        }
        AuthorizedContext ctx = inv().storeContext(header, h.storeId);
        if (!inv().can(ctx, PurchaseSupport.VIEW)) {
            throw BusinessException.notFound("Purchase return");
        }
        return toDto(ctx, h);
    }

    @Transactional
    public ReturnDto create(ReturnRequest request) {
        AuthorizedContext ctx = inv().requireStoreHeader(PurchaseSupport.RETURN_MANAGE);
        LocalDate today = inv().today(ctx);
        Invoice invoice = invoice(ctx, request.invoiceId(), false);
        List<Computed> lines = compute(ctx, invoice, request.lines(), false);
        Totals totals = PurchaseMath.totals(lines.stream().map(Computed::amounts).toList());

        UUID id = UUID.randomUUID();
        String docNo = inv().nextNumber(ctx, "PURCHASE_RETURN", "purchase.return_prefix", today);
        jdbc.update("""
                        INSERT INTO purchase_returns (id, tenant_id, organization_id, store_id, supplier_id, invoice_id, doc_no,
                            return_date, reason, taxable_amount, cgst_amount, sgst_amount, igst_amount, cess_amount,
                            round_off, net_amount, created_by, updated_by)
                        VALUES (:id, :tenantId, :orgId, :storeId, :supplierId, :invoiceId, :docNo, :today, :reason, :taxable,
                            :cgst, :sgst, :igst, :cess, :roundOff, :net, :userId, :userId)""",
                new MapSqlParameterSource().addValue("id", id).addValue("tenantId", ctx.tenantId())
                        .addValue("orgId", ctx.organizationId()).addValue("storeId", ctx.storeId())
                        .addValue("supplierId", invoice.supplierId).addValue("invoiceId", invoice.id)
                        .addValue("docNo", docNo).addValue("today", today)
                        .addValue("reason", text(request.reason()), Types.VARCHAR)
                        .addValue("taxable", totals.taxable()).addValue("cgst", totals.cgst())
                        .addValue("sgst", totals.sgst()).addValue("igst", totals.igst()).addValue("cess", totals.cess())
                        .addValue("roundOff", totals.roundOff()).addValue("net", totals.net())
                        .addValue("userId", ctx.userId()));
        int no = 1;
        for (Computed c : lines) {
            LineAmounts a = c.amounts();
            jdbc.update("""
                            INSERT INTO purchase_return_lines (return_id, organization_id, line_no, invoice_line_id, product_id,
                                batch_id, quantity, rate, taxable_amount, cgst_amount, sgst_amount, igst_amount,
                                cess_amount, line_total)
                            VALUES (:returnId, :orgId, :no, :lineId, :productId, :batchId, :qty, :rate, :taxable, :cgst,
                                :sgst, :igst, :cess, :total)""",
                    new MapSqlParameterSource().addValue("returnId", id).addValue("orgId", ctx.organizationId())
                            .addValue("no", no++).addValue("lineId", c.invoiceLineId()).addValue("productId", c.productId())
                            .addValue("batchId", c.batchId()).addValue("qty", c.quantity()).addValue("rate", c.rate())
                            .addValue("taxable", a.taxable()).addValue("cgst", a.cgst()).addValue("sgst", a.sgst())
                            .addValue("igst", a.igst()).addValue("cess", a.cess()).addValue("total", a.total()));
        }
        support.audit(ctx, ctx.storeId(), "purchase_return", id, "PURCHASE_RETURN_CREATED",
                Map.of("docNo", docNo, "invoice", invoice.docNo));
        return toDto(ctx, load(ctx, id, false));
    }

    /** Posts a draft return: stock out, invoice returned quantities and amount, supplier ledger debit. */
    @Transactional
    public ReturnDto post(UUID id, Long version) {
        AuthorizedContext header = inv().headerContext();
        Header h = load(header, id, true);
        AuthorizedContext ctx = inv().requireAtStore(header, h.storeId, PurchaseSupport.RETURN_MANAGE);
        if (!"DRAFT".equals(h.status)) {
            throw PurchaseSupport.invalidStatus("Return", h.docNo, h.status);
        }
        PurchaseSupport.checkVersion(h.version, version, "purchase_return", id);
        LocalDate today = inv().today(ctx);
        Invoice invoice = invoice(ctx, h.invoiceId, true);
        List<ReturnLineRequest> requested = jdbc.query(
                "SELECT invoice_line_id, quantity FROM purchase_return_lines WHERE return_id = :id ORDER BY line_no",
                Map.of("id", id), (rs, i) -> new ReturnLineRequest(rs.getObject("invoice_line_id", UUID.class),
                        rs.getBigDecimal("quantity")));
        // Re-check against the locked invoice lines; amounts were fixed when the draft was saved.
        List<Computed> lines = compute(ctx, invoice, requested, true);

        List<StockPosting.Line> stock = new ArrayList<>();
        List<UUID> returnLineIds = jdbc.queryForList(
                "SELECT id FROM purchase_return_lines WHERE return_id = :id ORDER BY line_no", Map.of("id", id), UUID.class);
        for (int i = 0; i < lines.size(); i++) {
            Computed c = lines.get(i);
            stock.add(StockPosting.Line.change(ctx.storeId(), c.batchId(), c.quantity().negate(),
                    MovementType.PURCHASE_RETURN, returnLineIds.get(i), "Return to supplier, bill " + invoice.billNo));
            jdbc.update("UPDATE purchase_invoice_lines SET returned_quantity = returned_quantity + :qty WHERE id = :id",
                    Map.of("qty", c.quantity(), "id", c.invoiceLineId()));
        }
        ledger.post(new StockPosting(ctx.tenantId(), ctx.organizationId(), ctx.userId(), REFERENCE_TYPE, id, h.docNo,
                today, stock));
        BigDecimal net = jdbc.queryForObject("SELECT net_amount FROM purchase_returns WHERE id = :id",
                Map.of("id", id), BigDecimal.class);
        jdbc.update("""
                        UPDATE purchase_invoices SET returned_amount = returned_amount + :net, updated_at = now(),
                               version = version + 1 WHERE id = :id""",
                Map.of("net", net, "id", invoice.id));
        jdbc.update("""
                        UPDATE purchase_returns SET status = 'POSTED', return_date = :today, posted_by = :userId,
                               posted_at = now(), updated_at = now(), updated_by = :userId, version = version + 1
                        WHERE id = :id""",
                Map.of("id", id, "userId", ctx.userId(), "today", today));
        support.ledger(ctx, h.storeId, invoice.supplierId, today, "RETURN", net, BigDecimal.ZERO, REFERENCE_TYPE, id,
                h.docNo, "Debit note against bill " + invoice.billNo);
        support.audit(ctx, h.storeId, "purchase_return", id, "PURCHASE_RETURN_POSTED",
                Map.of("docNo", h.docNo, "netAmount", net));
        return toDto(ctx, load(ctx, id, false));
    }

    @Transactional
    public ReturnDto cancel(UUID id, Long version) {
        AuthorizedContext header = inv().headerContext();
        Header h = load(header, id, true);
        AuthorizedContext ctx = inv().requireAtStore(header, h.storeId, PurchaseSupport.RETURN_MANAGE);
        if (!"DRAFT".equals(h.status)) {
            throw PurchaseSupport.invalidStatus("Return", h.docNo, h.status);
        }
        PurchaseSupport.checkVersion(h.version, version, "purchase_return", id);
        jdbc.update("""
                        UPDATE purchase_returns SET status = 'CANCELLED', cancelled_by = :userId, cancelled_at = now(),
                               updated_at = now(), updated_by = :userId, version = version + 1 WHERE id = :id""",
                Map.of("id", id, "userId", ctx.userId()));
        support.audit(ctx, h.storeId, "purchase_return", id, "PURCHASE_RETURN_CANCELLED", Map.of("docNo", h.docNo));
        return toDto(ctx, load(ctx, id, false));
    }

    // ------------------------------------------------------------------ helpers

    private static final class Invoice {
        UUID id;
        UUID supplierId;
        String docNo;
        String billNo;
        String taxMode;
    }

    /** A posted invoice of the store within the return window. */
    private Invoice invoice(AuthorizedContext ctx, UUID invoiceId, boolean lock) {
        Map<String, Object> row = jdbc.query("""
                        SELECT id, store_id, supplier_id, doc_no, supplier_invoice_no, tax_mode, status, received_date
                        FROM purchase_invoices WHERE id = :id AND organization_id = :orgId""" + (lock ? " FOR UPDATE" : ""),
                Map.of("id", invoiceId, "orgId", ctx.organizationId()), rs -> {
                    if (!rs.next()) {
                        return null;
                    }
                    Map<String, Object> m = new HashMap<>();
                    m.put("store", rs.getObject("store_id", UUID.class));
                    m.put("supplier", rs.getObject("supplier_id", UUID.class));
                    m.put("docNo", rs.getString("doc_no"));
                    m.put("billNo", rs.getString("supplier_invoice_no"));
                    m.put("taxMode", rs.getString("tax_mode"));
                    m.put("status", rs.getString("status"));
                    m.put("received", rs.getObject("received_date", LocalDate.class));
                    return m;
                });
        if (row == null || !ctx.storeId().equals(row.get("store"))) {
            throw BusinessException.badRequest("INVALID_REFERENCE", "invoiceId", "Purchase invoice not found in this store");
        }
        if (!"POSTED".equals(row.get("status"))) {
            throw BusinessException.badRequest("INVALID_REFERENCE", "invoiceId", "Only posted invoices can be returned");
        }
        int window = configurationService.getInt("purchase.return_window_days", ConfigChain.of(ctx.organizationLevel()));
        if (((LocalDate) row.get("received")).plusDays(window).isBefore(inv().today(ctx))) {
            throw BusinessException.badRequest("RETURN_WINDOW_PASSED", "invoiceId",
                    "Returns are accepted within " + window + " days of receipt");
        }
        Invoice inv = new Invoice();
        inv.id = invoiceId;
        inv.supplierId = (UUID) row.get("supplier");
        inv.docNo = (String) row.get("docNo");
        inv.billNo = (String) row.get("billNo");
        inv.taxMode = (String) row.get("taxMode");
        return inv;
    }

    private record Computed(UUID invoiceLineId, UUID productId, UUID batchId, BigDecimal quantity, BigDecimal rate,
                            LineAmounts amounts) {
    }

    private List<Computed> compute(AuthorizedContext ctx, Invoice invoice, List<ReturnLineRequest> lines, boolean lock) {
        boolean intra = "INTRA".equals(invoice.taxMode);
        Set<UUID> seen = new HashSet<>();
        List<Computed> out = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            ReturnLineRequest r = lines.get(i);
            String f = "lines." + i + ".";
            if (!seen.add(r.invoiceLineId())) {
                throw BusinessException.badRequest("DUPLICATE_LINE", f + "invoiceLineId", "This invoice line is listed twice");
            }
            Map<String, Object> l = jdbc.query("""
                            SELECT l.product_id, l.batch_id, l.quantity, l.free_quantity, l.returned_quantity,
                                   round(l.taxable_amount / (l.quantity + l.free_quantity), 2) AS taxable_rate,
                                   l.gst_rate, l.cess_rate, p.allow_loose_sale
                            FROM purchase_invoice_lines l JOIN products p ON p.id = l.product_id
                            WHERE l.id = :id AND l.invoice_id = :invoiceId""" + (lock ? " FOR UPDATE OF l" : ""),
                    Map.of("id", r.invoiceLineId(), "invoiceId", invoice.id), rs -> {
                        if (!rs.next()) {
                            return null;
                        }
                        Map<String, Object> m = new HashMap<>();
                        m.put("product", rs.getObject("product_id", UUID.class));
                        m.put("batch", rs.getObject("batch_id", UUID.class));
                        m.put("returnable", rs.getBigDecimal("quantity").add(rs.getBigDecimal("free_quantity"))
                                .subtract(rs.getBigDecimal("returned_quantity")));
                        // Taxable value per pack (free goods included). Not cost_price: for stores without
                        // input tax credit the cost carries the GST paid, which the debit note charges again.
                        m.put("cost", rs.getBigDecimal("taxable_rate"));
                        m.put("gst", rs.getBigDecimal("gst_rate"));
                        m.put("cess", rs.getBigDecimal("cess_rate"));
                        m.put("loose", rs.getBoolean("allow_loose_sale"));
                        return m;
                    });
            if (l == null) {
                throw BusinessException.badRequest("INVALID_REFERENCE", f + "invoiceLineId", "Line not found on the invoice");
            }
            if (!(Boolean) l.get("loose") && !StockMath.isWhole(r.quantity())) {
                throw BusinessException.badRequest("QUANTITY_NOT_WHOLE", f + "quantity", "This product is stocked in whole packs");
            }
            BigDecimal returnable = (BigDecimal) l.get("returnable");
            if (r.quantity().compareTo(returnable) > 0) {
                String message = "Only " + returnable.stripTrailingZeros().toPlainString() + " can still be returned";
                throw new BusinessException(HttpStatus.CONFLICT, "RETURN_EXCEEDS_INVOICE", message,
                        List.of(new com.finsure.common.api.ApiError.FieldError(f + "quantity", message)));
            }
            BigDecimal rate = (BigDecimal) l.get("cost");
            BigDecimal taxable = PurchaseMath.money(r.quantity().multiply(rate));
            LineAmounts amounts = PurchaseMath.taxed(taxable, taxable, BigDecimal.ZERO.setScale(2),
                    (BigDecimal) l.get("gst"), (BigDecimal) l.get("cess"), intra, r.quantity(), true);
            out.add(new Computed(r.invoiceLineId(), (UUID) l.get("product"), (UUID) l.get("batch"), r.quantity(), rate,
                    amounts));
        }
        return out;
    }

    private static final class Header {
        UUID id;
        UUID storeId;
        UUID invoiceId;
        String docNo;
        String status;
        long version;
    }

    private Header load(AuthorizedContext header, UUID id, boolean lock) {
        Header h = jdbc.query("""
                        SELECT id, store_id, invoice_id, doc_no, status, version FROM purchase_returns
                        WHERE id = :id AND organization_id = :orgId""" + (lock ? " FOR UPDATE" : ""),
                Map.of("id", id, "orgId", header.organizationId()), rs -> {
                    if (!rs.next()) {
                        return null;
                    }
                    Header x = new Header();
                    x.id = rs.getObject("id", UUID.class);
                    x.storeId = rs.getObject("store_id", UUID.class);
                    x.invoiceId = rs.getObject("invoice_id", UUID.class);
                    x.docNo = rs.getString("doc_no");
                    x.status = rs.getString("status");
                    x.version = rs.getLong("version");
                    return x;
                });
        if (h == null) {
            throw BusinessException.notFound("Purchase return");
        }
        return h;
    }

    private ReturnDto toDto(AuthorizedContext storeCtx, Header h) {
        AuthorizedContext ctx = InventorySupport.withStore(storeCtx, h.storeId);
        boolean canManage = inv().can(ctx, PurchaseSupport.RETURN_MANAGE);
        boolean draft = "DRAFT".equals(h.status);
        Actions actions = new Actions(false, draft && canManage, false, false, draft && canManage, false, false);
        List<ReturnLineDto> lines = jdbc.query("""
                        SELECT rl.*, p.name AS product_name, p.strength, b.batch_no, b.expiry_date
                        FROM purchase_return_lines rl
                        JOIN products p ON p.id = rl.product_id
                        JOIN stock_batches b ON b.id = rl.batch_id
                        WHERE rl.return_id = :id ORDER BY rl.line_no""",
                Map.of("id", h.id), (rs, i) -> new ReturnLineDto(rs.getObject("id", UUID.class), rs.getInt("line_no"),
                        rs.getObject("invoice_line_id", UUID.class), rs.getObject("product_id", UUID.class),
                        rs.getString("product_name"), rs.getString("strength"), rs.getObject("batch_id", UUID.class),
                        rs.getString("batch_no"), rs.getObject("expiry_date", LocalDate.class),
                        rs.getBigDecimal("quantity"), rs.getBigDecimal("rate"), rs.getBigDecimal("taxable_amount"),
                        rs.getBigDecimal("cgst_amount"), rs.getBigDecimal("sgst_amount"),
                        rs.getBigDecimal("igst_amount"), rs.getBigDecimal("cess_amount"), rs.getBigDecimal("line_total")));
        return jdbc.query("""
                        SELECT r.*, s.name AS store_name, su.name AS supplier_name, i.doc_no AS invoice_doc_no,
                               i.supplier_invoice_no, uc.full_name AS created_name, up.full_name AS posted_name
                        FROM purchase_returns r
                        JOIN stores s ON s.id = r.store_id
                        JOIN suppliers su ON su.id = r.supplier_id
                        JOIN purchase_invoices i ON i.id = r.invoice_id
                        LEFT JOIN user_profiles uc ON uc.user_id = r.created_by
                        LEFT JOIN user_profiles up ON up.user_id = r.posted_by
                        WHERE r.id = :id""",
                Map.of("id", h.id), rs -> {
                    rs.next();
                    return new ReturnDto(rs.getObject("id", UUID.class), rs.getString("doc_no"),
                            rs.getObject("return_date", LocalDate.class), rs.getString("status"),
                            rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                            rs.getObject("supplier_id", UUID.class), rs.getString("supplier_name"),
                            rs.getObject("invoice_id", UUID.class), rs.getString("invoice_doc_no"),
                            rs.getString("supplier_invoice_no"), rs.getString("reason"),
                            rs.getBigDecimal("taxable_amount"), rs.getBigDecimal("cgst_amount"),
                            rs.getBigDecimal("sgst_amount"), rs.getBigDecimal("igst_amount"),
                            rs.getBigDecimal("cess_amount"), rs.getBigDecimal("round_off"),
                            rs.getBigDecimal("net_amount"), rs.getString("created_name"), instant(rs, "created_at"),
                            rs.getString("posted_name"), instant(rs, "posted_at"), instant(rs, "cancelled_at"), lines,
                            actions, rs.getLong("version"));
                });
    }
}
