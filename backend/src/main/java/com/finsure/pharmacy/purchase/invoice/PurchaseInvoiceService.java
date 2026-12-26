package com.finsure.pharmacy.purchase.invoice;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.api.ApiError;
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
import com.finsure.pharmacy.purchase.PurchaseSupport.SupplierRow;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.Actions;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.InvoiceDto;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.InvoiceLineDto;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.InvoiceLineRequest;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.InvoiceListItem;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.InvoiceRequest;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.finsure.pharmacy.common.MasterDataSupport.text;
import static com.finsure.pharmacy.purchase.PurchaseSupport.instant;

/**
 * Purchase invoices (supplier bills). Life cycle DRAFT → (PENDING_APPROVAL →) POSTED, or
 * REJECTED / CANCELLED. Posting is one transaction: batches and PURCHASE movements through
 * {@link StockLedgerService}, purchase order receipt, due date and the supplier ledger credit.
 * Posted invoices are never edited; goods go back through purchase returns.
 */
@Service
@RequiredArgsConstructor
public class PurchaseInvoiceService {

    static final String REFERENCE_TYPE = "PURCHASE_INVOICE";

    private final PurchaseSupport support;
    private final StockLedgerService ledger;
    private final ConfigurationService configurationService;
    private final NamedParameterJdbcTemplate jdbc;

    private InventorySupport inv() {
        return support.inventory();
    }

    // ------------------------------------------------------------------ reads

    @Transactional(readOnly = true)
    public PageResponse<InvoiceListItem> list(String status, UUID supplierId, String query, boolean outstandingOnly,
                                              UUID storeId, int page, int size) {
        AuthorizedContext header = inv().headerContext();
        Set<UUID> stores = inv().storesWith(header, PurchaseSupport.VIEW, storeId);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", header.organizationId()).addValue("stores", stores)
                .addValue("status", text(status), Types.VARCHAR).addValue("supplierId", supplierId, Types.OTHER)
                .addValue("q", MasterDataSupport.like(query), Types.VARCHAR).addValue("outstanding", outstandingOnly)
                .addValue("limit", safeSize).addValue("offset", (long) safePage * safeSize);
        String from = """
                 FROM purchase_invoices i
                 JOIN stores s ON s.id = i.store_id
                 JOIN suppliers su ON su.id = i.supplier_id
                WHERE i.organization_id = :orgId AND i.store_id IN (:stores)
                  AND (CAST(:status AS varchar) IS NULL OR i.status = CAST(:status AS varchar))
                  AND (CAST(:supplierId AS uuid) IS NULL OR i.supplier_id = CAST(:supplierId AS uuid))
                  AND (CAST(:q AS varchar) IS NULL OR lower(i.doc_no) LIKE CAST(:q AS varchar)
                       OR lower(i.supplier_invoice_no) LIKE CAST(:q AS varchar) OR lower(su.name) LIKE CAST(:q AS varchar))
                  AND (NOT :outstanding OR (i.status = 'POSTED' AND i.net_amount - i.paid_amount - i.returned_amount > 0))
                """;
        Long total = jdbc.queryForObject("SELECT count(*) " + from, params, Long.class);
        List<InvoiceListItem> items = jdbc.query("""
                        SELECT i.*, s.name AS store_name, su.name AS supplier_name,
                               (SELECT count(*) FROM purchase_invoice_lines l WHERE l.invoice_id = i.id) AS line_count
                        """ + from + " ORDER BY i.created_at DESC LIMIT :limit OFFSET :offset",
                params, (rs, i) -> new InvoiceListItem(rs.getObject("id", UUID.class), rs.getString("doc_no"),
                        rs.getString("supplier_invoice_no"), rs.getObject("supplier_invoice_date", LocalDate.class),
                        rs.getObject("received_date", LocalDate.class), rs.getObject("due_date", LocalDate.class),
                        rs.getString("status"), rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                        rs.getObject("supplier_id", UUID.class), rs.getString("supplier_name"),
                        rs.getBigDecimal("net_amount"), rs.getBigDecimal("paid_amount"),
                        rs.getBigDecimal("returned_amount"), outstanding(rs.getString("status"),
                        rs.getBigDecimal("net_amount"), rs.getBigDecimal("paid_amount"), rs.getBigDecimal("returned_amount")),
                        rs.getInt("line_count"), instant(rs, "created_at")));
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public InvoiceDto get(UUID id) {
        AuthorizedContext header = inv().headerContext();
        Header h = load(header, id, false);
        if (header.storeId() != null && !header.storeId().equals(h.storeId)) {
            throw BusinessException.notFound("Purchase invoice");
        }
        AuthorizedContext ctx = inv().storeContext(header, h.storeId);
        if (!inv().can(ctx, PurchaseSupport.VIEW)) {
            throw BusinessException.notFound("Purchase invoice");
        }
        return toDto(ctx, h);
    }

    // ------------------------------------------------------------------ drafts

    @Transactional
    public InvoiceDto create(InvoiceRequest request) {
        AuthorizedContext ctx = inv().requireStoreHeader(PurchaseSupport.INVOICE_MANAGE);
        UUID id = UUID.randomUUID();
        Prepared p = prepare(ctx, request, null);
        LocalDate today = inv().today(ctx);
        String docNo = inv().nextNumber(ctx, "PURCHASE_INVOICE", "purchase.invoice_prefix", today);
        jdbc.update("""
                        INSERT INTO purchase_invoices (id, tenant_id, organization_id, store_id, supplier_id, purchase_order_id,
                            doc_no, supplier_invoice_no, supplier_invoice_date, received_date, tax_mode, supplier_total,
                            remarks, created_by, updated_by)
                        VALUES (:id, :tenantId, :orgId, :storeId, :supplierId, :poId, :docNo, :billNo, :billDate, :today,
                            :taxMode, :supplierTotal, :remarks, :userId, :userId)""",
                new MapSqlParameterSource().addValue("id", id).addValue("tenantId", ctx.tenantId())
                        .addValue("orgId", ctx.organizationId()).addValue("storeId", ctx.storeId())
                        .addValue("supplierId", request.supplierId()).addValue("poId", request.purchaseOrderId(), Types.OTHER)
                        .addValue("docNo", docNo).addValue("billNo", request.supplierInvoiceNo().trim())
                        .addValue("billDate", request.supplierInvoiceDate()).addValue("today", today)
                        .addValue("taxMode", p.taxMode).addValue("supplierTotal", request.supplierTotal(), Types.NUMERIC)
                        .addValue("remarks", text(request.remarks()), Types.VARCHAR).addValue("userId", ctx.userId()));
        saveLines(ctx, id, p);
        support.audit(ctx, ctx.storeId(), "purchase_invoice", id, "PURCHASE_INVOICE_CREATED",
                Map.of("docNo", docNo, "supplierInvoiceNo", request.supplierInvoiceNo().trim()));
        return toDto(ctx, load(ctx, id, false));
    }

    @Transactional
    public InvoiceDto update(UUID id, InvoiceRequest request) {
        AuthorizedContext header = inv().headerContext();
        Header h = load(header, id, true);
        AuthorizedContext ctx = inv().requireAtStore(header, h.storeId, PurchaseSupport.INVOICE_MANAGE);
        requireStatus(h, "DRAFT");
        PurchaseSupport.checkVersion(h.version, request.version(), "purchase_invoice", id);
        Prepared p = prepare(ctx, request, id);
        jdbc.update("""
                        UPDATE purchase_invoices SET supplier_id = :supplierId, purchase_order_id = :poId,
                               supplier_invoice_no = :billNo, supplier_invoice_date = :billDate, tax_mode = :taxMode,
                               supplier_total = :supplierTotal, remarks = :remarks, updated_at = now(),
                               updated_by = :userId, version = version + 1
                        WHERE id = :id""",
                new MapSqlParameterSource().addValue("id", id).addValue("supplierId", request.supplierId())
                        .addValue("poId", request.purchaseOrderId(), Types.OTHER)
                        .addValue("billNo", request.supplierInvoiceNo().trim())
                        .addValue("billDate", request.supplierInvoiceDate()).addValue("taxMode", p.taxMode)
                        .addValue("supplierTotal", request.supplierTotal(), Types.NUMERIC)
                        .addValue("remarks", text(request.remarks()), Types.VARCHAR).addValue("userId", ctx.userId()));
        jdbc.update("DELETE FROM purchase_invoice_lines WHERE invoice_id = :id", Map.of("id", id));
        saveLines(ctx, id, p);
        support.audit(ctx, h.storeId, "purchase_invoice", id, "PURCHASE_INVOICE_UPDATED", Map.of("docNo", h.docNo));
        return toDto(ctx, load(ctx, id, false));
    }

    // ------------------------------------------------------------------ actions

    @Transactional
    public InvoiceDto submit(UUID id, Long version) {
        AuthorizedContext header = inv().headerContext();
        Header h = load(header, id, true);
        AuthorizedContext ctx = inv().requireAtStore(header, h.storeId, PurchaseSupport.INVOICE_MANAGE);
        requireStatus(h, "DRAFT");
        PurchaseSupport.checkVersion(h.version, version, "purchase_invoice", id);
        jdbc.update("""
                        UPDATE purchase_invoices SET submitted_by = :userId, submitted_at = now(), updated_at = now(),
                               updated_by = :userId, version = version + 1 WHERE id = :id""",
                Map.of("id", id, "userId", ctx.userId()));
        if (inv().configBoolean(ctx, "purchase.approval_required")) {
            jdbc.update("UPDATE purchase_invoices SET status = 'PENDING_APPROVAL' WHERE id = :id", Map.of("id", id));
            support.audit(ctx, h.storeId, "purchase_invoice", id, "PURCHASE_INVOICE_SUBMITTED", Map.of("docNo", h.docNo));
        } else {
            post(ctx, h);
        }
        return toDto(ctx, load(ctx, id, false));
    }

    @Transactional
    public InvoiceDto approve(UUID id, Long version) {
        AuthorizedContext header = inv().headerContext();
        Header h = load(header, id, true);
        AuthorizedContext ctx = inv().requireAtStore(header, h.storeId, PurchaseSupport.APPROVE);
        requireStatus(h, "PENDING_APPROVAL");
        PurchaseSupport.checkVersion(h.version, version, "purchase_invoice", id);
        if (isOwn(h, ctx.userId()) && !inv().configBoolean(ctx, "purchase.allow_self_approval")) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "SELF_APPROVAL_NOT_ALLOWED",
                    "Another user must approve an invoice you entered");
        }
        jdbc.update("""
                        UPDATE purchase_invoices SET approved_by = :userId, approved_at = now(), updated_at = now(),
                               updated_by = :userId, version = version + 1 WHERE id = :id""",
                Map.of("id", id, "userId", ctx.userId()));
        support.audit(ctx, h.storeId, "purchase_invoice", id, "PURCHASE_INVOICE_APPROVED", Map.of("docNo", h.docNo));
        post(ctx, h);
        return toDto(ctx, load(ctx, id, false));
    }

    @Transactional
    public InvoiceDto reject(UUID id, Long version, String reason) {
        AuthorizedContext header = inv().headerContext();
        Header h = load(header, id, true);
        AuthorizedContext ctx = inv().requireAtStore(header, h.storeId, PurchaseSupport.APPROVE);
        requireStatus(h, "PENDING_APPROVAL");
        PurchaseSupport.checkVersion(h.version, version, "purchase_invoice", id);
        jdbc.update("""
                        UPDATE purchase_invoices SET status = 'REJECTED', rejected_by = :userId, rejected_at = now(),
                               rejection_reason = :reason, updated_at = now(), updated_by = :userId,
                               version = version + 1 WHERE id = :id""",
                Map.of("id", id, "userId", ctx.userId(), "reason", reason.trim()));
        support.audit(ctx, h.storeId, "purchase_invoice", id, "PURCHASE_INVOICE_REJECTED",
                Map.of("docNo", h.docNo, "reason", reason.trim()));
        return toDto(ctx, load(ctx, id, false));
    }

    @Transactional
    public InvoiceDto cancel(UUID id, Long version) {
        AuthorizedContext header = inv().headerContext();
        Header h = load(header, id, true);
        AuthorizedContext ctx = inv().storeContext(header, h.storeId);
        if (!inv().can(ctx, PurchaseSupport.INVOICE_MANAGE) && !inv().can(ctx, PurchaseSupport.APPROVE)) {
            inv().requireAtStore(header, h.storeId, PurchaseSupport.INVOICE_MANAGE);
        }
        if (!"DRAFT".equals(h.status) && !"PENDING_APPROVAL".equals(h.status)) {
            throw PurchaseSupport.invalidStatus("Invoice", h.docNo, h.status);
        }
        PurchaseSupport.checkVersion(h.version, version, "purchase_invoice", id);
        jdbc.update("""
                        UPDATE purchase_invoices SET status = 'CANCELLED', cancelled_by = :userId, cancelled_at = now(),
                               updated_at = now(), updated_by = :userId, version = version + 1 WHERE id = :id""",
                Map.of("id", id, "userId", ctx.userId()));
        support.audit(ctx, h.storeId, "purchase_invoice", id, "PURCHASE_INVOICE_CANCELLED", Map.of("docNo", h.docNo));
        return toDto(ctx, load(ctx, id, false));
    }

    // ------------------------------------------------------------------ posting

    private void post(AuthorizedContext ctx, Header h) {
        LocalDate today = inv().today(ctx);
        SupplierRow supplier = support.supplier(ctx, h.supplierId, false);
        record PostLine(UUID id, UUID poLineId, BigDecimal quantity) {
        }
        List<PostLine> postLines = new ArrayList<>();
        List<StockPosting.Line> stock = new ArrayList<>();
        String reason = "Purchase from " + supplier.name();
        jdbc.query("""
                        SELECT id, product_id, po_line_id, batch_no, mfg_date, expiry_date, mrp, selling_price, quantity,
                               free_quantity, cost_price
                        FROM purchase_invoice_lines WHERE invoice_id = :id ORDER BY line_no""",
                Map.of("id", h.id), rs -> {
                    UUID lineId = rs.getObject("id", UUID.class);
                    BigDecimal qty = rs.getBigDecimal("quantity");
                    postLines.add(new PostLine(lineId, rs.getObject("po_line_id", UUID.class), qty));
                    stock.add(StockPosting.Line.receive(ctx.storeId(), new StockPosting.NewBatch(
                                    rs.getObject("product_id", UUID.class), rs.getString("batch_no"),
                                    rs.getObject("mfg_date", LocalDate.class), rs.getObject("expiry_date", LocalDate.class),
                                    rs.getBigDecimal("mrp"), rs.getBigDecimal("cost_price"),
                                    rs.getBigDecimal("selling_price"), h.supplierId),
                            qty.add(rs.getBigDecimal("free_quantity")), MovementType.PURCHASE, lineId, reason));
                });
        if (stock.isEmpty()) {
            throw BusinessException.badRequest("NO_LINES", "Add at least one line");
        }
        var movements = ledger.post(new StockPosting(ctx.tenantId(), ctx.organizationId(), ctx.userId(),
                REFERENCE_TYPE, h.id, h.docNo, today, stock));
        for (int i = 0; i < movements.size(); i++) {
            jdbc.update("UPDATE purchase_invoice_lines SET batch_id = :batchId WHERE id = :id",
                    Map.of("batchId", movements.get(i).batchId(), "id", postLines.get(i).id()));
        }

        if (h.purchaseOrderId != null) {
            String poStatus = jdbc.queryForObject("SELECT status FROM purchase_orders WHERE id = :id FOR UPDATE",
                    Map.of("id", h.purchaseOrderId), String.class);
            if (!"ORDERED".equals(poStatus) && !"PARTIALLY_RECEIVED".equals(poStatus)) {
                throw BusinessException.badRequest("INVALID_REFERENCE", "purchaseOrderId",
                        "The purchase order is " + poStatus.toLowerCase().replace('_', ' '));
            }
            for (PostLine l : postLines) {
                if (l.poLineId() != null) {
                    jdbc.update("UPDATE purchase_order_lines SET received_quantity = received_quantity + :qty WHERE id = :id",
                            Map.of("qty", l.quantity(), "id", l.poLineId()));
                }
            }
            jdbc.update("""
                            UPDATE purchase_orders o SET status = CASE
                                   WHEN NOT EXISTS (SELECT 1 FROM purchase_order_lines l WHERE l.order_id = o.id
                                                    AND l.received_quantity < l.quantity) THEN 'RECEIVED'
                                   ELSE 'PARTIALLY_RECEIVED' END,
                                   updated_at = now(), version = version + 1
                            WHERE id = :id""", Map.of("id", h.purchaseOrderId));
        }

        Map<String, Object> amounts = jdbc.queryForMap(
                "SELECT net_amount, supplier_invoice_date, supplier_invoice_no FROM purchase_invoices WHERE id = :id",
                Map.of("id", h.id));
        LocalDate billDate = ((java.sql.Date) amounts.get("supplier_invoice_date")).toLocalDate();
        jdbc.update("""
                        UPDATE purchase_invoices SET status = 'POSTED', posted_by = :userId, posted_at = now(),
                               due_date = :due, updated_at = now(), updated_by = :userId, version = version + 1
                        WHERE id = :id""",
                Map.of("id", h.id, "userId", ctx.userId(), "due", billDate.plusDays(supplier.creditDays())));
        support.ledger(ctx, ctx.storeId(), h.supplierId, today, "INVOICE", BigDecimal.ZERO,
                (BigDecimal) amounts.get("net_amount"), REFERENCE_TYPE, h.id, h.docNo,
                "Bill " + amounts.get("supplier_invoice_no"));
        support.audit(ctx, h.storeId, "purchase_invoice", h.id, "PURCHASE_INVOICE_POSTED",
                Map.of("docNo", h.docNo, "netAmount", amounts.get("net_amount"), "movements", movements.size()));
    }

    // ------------------------------------------------------------------ validation and amounts

    private record PreparedLine(InvoiceLineRequest r, BigDecimal free, BigDecimal discountPercent,
                                BigDecimal sellingPrice, String hsn, UUID taxCategoryId, BigDecimal gstRate,
                                BigDecimal cessRate, LineAmounts amounts) {
    }

    private record Prepared(String taxMode, List<PreparedLine> lines, Totals totals) {
    }

    private Prepared prepare(AuthorizedContext ctx, InvoiceRequest r, UUID selfId) {
        LocalDate today = inv().today(ctx);
        SupplierRow supplier = support.supplier(ctx, r.supplierId(), true);
        if (r.supplierInvoiceDate().isAfter(today)) {
            throw BusinessException.badRequest("INVALID_DATE", "supplierInvoiceDate", "The bill date can't be in the future");
        }
        Integer duplicates = jdbc.queryForObject("""
                        SELECT count(*) FROM purchase_invoices WHERE organization_id = :orgId AND supplier_id = :supplierId
                          AND upper(supplier_invoice_no) = upper(:billNo) AND status NOT IN ('CANCELLED', 'REJECTED')
                          AND (CAST(:selfId AS uuid) IS NULL OR id <> CAST(:selfId AS uuid))""",
                new MapSqlParameterSource().addValue("orgId", ctx.organizationId()).addValue("supplierId", r.supplierId())
                        .addValue("billNo", r.supplierInvoiceNo().trim()).addValue("selfId", selfId, Types.OTHER),
                Integer.class);
        if (duplicates != null && duplicates > 0) {
            throw BusinessException.conflict("DUPLICATE_SUPPLIER_INVOICE", "supplierInvoiceNo",
                    "Bill " + r.supplierInvoiceNo().trim() + " of this supplier is already entered");
        }
        if (r.purchaseOrderId() != null) {
            Map<String, Object> po = jdbc.query("""
                            SELECT store_id, supplier_id, status FROM purchase_orders WHERE id = :id AND organization_id = :orgId""",
                    Map.of("id", r.purchaseOrderId(), "orgId", ctx.organizationId()),
                    rs -> rs.next() ? Map.of("store", rs.getObject("store_id", UUID.class),
                            "supplier", rs.getObject("supplier_id", UUID.class), "status", rs.getString("status")) : null);
            if (po == null || !ctx.storeId().equals(po.get("store")) || !r.supplierId().equals(po.get("supplier"))) {
                throw BusinessException.badRequest("INVALID_REFERENCE", "purchaseOrderId",
                        "Purchase order not found for this store and supplier");
            }
            if (!Set.of("ORDERED", "PARTIALLY_RECEIVED").contains((String) po.get("status"))) {
                throw BusinessException.badRequest("INVALID_REFERENCE", "purchaseOrderId",
                        "The purchase order is not open for receipt");
            }
        }
        String taxMode = support.taxMode(ctx, supplier.stateCode());
        boolean intra = "INTRA".equals(taxMode);
        boolean itcEligible = support.claimsInputTaxCredit(ctx);
        boolean freeEnabled = configurationService.getBoolean("purchase.free_quantity_enabled",
                ConfigChain.of(ctx.organizationLevel()));
        boolean cessEnabled = configurationService.getBoolean("gst.cess_enabled", ConfigChain.of(ctx.organizationLevel()));

        List<PreparedLine> lines = new ArrayList<>();
        for (int i = 0; i < r.lines().size(); i++) {
            InvoiceLineRequest l = r.lines().get(i);
            String f = "lines." + i + ".";
            Map<String, Object> p = jdbc.query("""
                            SELECT p.status, p.allow_loose_sale, p.hsn_code, p.selling_price, p.tax_category_id,
                                   t.tax_type, t.gst_rate, t.cess_rate, sps.selling_price AS store_price
                            FROM products p JOIN tax_categories t ON t.id = p.tax_category_id
                            LEFT JOIN store_product_settings sps ON sps.product_id = p.id AND sps.store_id = :storeId
                            WHERE p.id = :id AND p.organization_id = :orgId""",
                    Map.of("id", l.productId(), "orgId", ctx.organizationId(), "storeId", ctx.storeId()),
                    rs -> {
                        if (!rs.next()) {
                            return null;
                        }
                        Map<String, Object> m = new java.util.HashMap<>();
                        m.put("status", rs.getString("status"));
                        m.put("loose", rs.getBoolean("allow_loose_sale"));
                        m.put("hsn", rs.getString("hsn_code"));
                        BigDecimal storePrice = rs.getBigDecimal("store_price");
                        m.put("price", storePrice != null ? storePrice : rs.getBigDecimal("selling_price"));
                        m.put("tax", rs.getObject("tax_category_id", UUID.class));
                        boolean taxable = "TAXABLE".equals(rs.getString("tax_type"));
                        m.put("gst", taxable ? rs.getBigDecimal("gst_rate") : BigDecimal.ZERO);
                        m.put("cess", taxable ? rs.getBigDecimal("cess_rate") : BigDecimal.ZERO);
                        return m;
                    });
            if (p == null) {
                throw BusinessException.badRequest("INVALID_REFERENCE", f + "productId", "Product not found");
            }
            if (!"ACTIVE".equals(p.get("status"))) {
                throw BusinessException.badRequest("INACTIVE_REFERENCE", f + "productId", "The product is inactive");
            }
            BigDecimal free = l.freeQuantity() == null ? BigDecimal.ZERO : l.freeQuantity();
            if (free.signum() > 0 && !freeEnabled) {
                throw BusinessException.badRequest("FREE_QUANTITY_DISABLED", f + "freeQuantity",
                        "Free quantity is turned off in the purchase settings");
            }
            if (!(Boolean) p.get("loose") && (!StockMath.isWhole(l.quantity()) || !StockMath.isWhole(free))) {
                throw BusinessException.badRequest("QUANTITY_NOT_WHOLE", f + "quantity", "This product is stocked in whole packs");
            }
            if (l.expiryDate().isBefore(today)) {
                throw BusinessException.badRequest("BATCH_EXPIRED", f + "expiryDate", "This batch has already expired");
            }
            if (l.mfgDate() != null && (l.mfgDate().isAfter(today) || l.mfgDate().isAfter(l.expiryDate()))) {
                throw BusinessException.badRequest("INVALID_DATE", f + "mfgDate",
                        "The manufacturing date must be before today and the expiry date");
            }
            BigDecimal selling = l.sellingPrice() != null ? l.sellingPrice()
                    : ((BigDecimal) p.get("price")).min(l.mrp());
            if (selling.compareTo(l.mrp()) > 0) {
                throw BusinessException.badRequest("PRICE_RULE", f + "sellingPrice", "The selling price can't exceed the MRP");
            }
            if (l.rate().compareTo(l.mrp()) > 0) {
                throw BusinessException.badRequest("PRICE_RULE", f + "rate", "The purchase rate can't exceed the MRP");
            }
            if (l.poLineId() != null) {
                UUID poProduct = jdbc.query("""
                                SELECT product_id FROM purchase_order_lines WHERE id = :id AND order_id = CAST(:poId AS uuid)""",
                        new MapSqlParameterSource().addValue("id", l.poLineId()).addValue("poId", r.purchaseOrderId(), Types.OTHER),
                        rs -> rs.next() ? rs.getObject("product_id", UUID.class) : null);
                if (poProduct == null || !poProduct.equals(l.productId())) {
                    throw BusinessException.badRequest("INVALID_REFERENCE", f + "poLineId",
                            "The order line doesn't belong to the purchase order or product");
                }
            }
            BigDecimal discount = l.discountPercent() == null ? BigDecimal.ZERO : l.discountPercent();
            BigDecimal cessRate = cessEnabled ? (BigDecimal) p.get("cess") : BigDecimal.ZERO;
            LineAmounts amounts = PurchaseMath.line(l.quantity(), free, l.rate(), discount, (BigDecimal) p.get("gst"),
                    cessRate, intra, itcEligible);
            lines.add(new PreparedLine(l, free, discount, selling, (String) p.get("hsn"), (UUID) p.get("tax"),
                    (BigDecimal) p.get("gst"), cessRate, amounts));
        }
        Totals totals = PurchaseMath.totals(lines.stream().map(PreparedLine::amounts).toList());
        if (r.supplierTotal() != null && r.supplierTotal().subtract(totals.net()).abs().compareTo(BigDecimal.ONE) > 0) {
            String message = "The calculated total " + totals.net() + " differs from the bill total " + r.supplierTotal();
            throw new BusinessException(HttpStatus.BAD_REQUEST, "TOTAL_MISMATCH", message,
                    List.of(new ApiError.FieldError("supplierTotal", message)));
        }
        return new Prepared(taxMode, lines, totals);
    }

    private void saveLines(AuthorizedContext ctx, UUID invoiceId, Prepared p) {
        int no = 1;
        for (PreparedLine pl : p.lines) {
            InvoiceLineRequest l = pl.r();
            LineAmounts a = pl.amounts();
            jdbc.update("""
                            INSERT INTO purchase_invoice_lines (invoice_id, organization_id, line_no, product_id, po_line_id,
                                batch_no, mfg_date, expiry_date, mrp, selling_price, quantity, free_quantity, rate,
                                discount_percent, gross_amount, discount_amount, taxable_amount, hsn_code, tax_category_id,
                                gst_rate, cess_rate, cgst_amount, sgst_amount, igst_amount, cess_amount, line_total, cost_price)
                            VALUES (:invoiceId, :orgId, :no, :productId, :poLineId, :batchNo, :mfg, :expiry, :mrp, :selling,
                                :qty, :free, :rate, :disc, :gross, :discount, :taxable, :hsn, :taxId, :gst, :cess, :cgst,
                                :sgst, :igst, :cessAmt, :total, :cost)""",
                    new MapSqlParameterSource().addValue("invoiceId", invoiceId).addValue("orgId", ctx.organizationId())
                            .addValue("no", no++).addValue("productId", l.productId())
                            .addValue("poLineId", l.poLineId(), Types.OTHER)
                            .addValue("batchNo", l.batchNo().trim().toUpperCase())
                            .addValue("mfg", l.mfgDate(), Types.DATE).addValue("expiry", l.expiryDate())
                            .addValue("mrp", l.mrp()).addValue("selling", pl.sellingPrice()).addValue("qty", l.quantity())
                            .addValue("free", pl.free()).addValue("rate", l.rate()).addValue("disc", pl.discountPercent())
                            .addValue("gross", a.gross()).addValue("discount", a.discount()).addValue("taxable", a.taxable())
                            .addValue("hsn", pl.hsn()).addValue("taxId", pl.taxCategoryId()).addValue("gst", pl.gstRate())
                            .addValue("cess", pl.cessRate()).addValue("cgst", a.cgst()).addValue("sgst", a.sgst())
                            .addValue("igst", a.igst()).addValue("cessAmt", a.cess()).addValue("total", a.total())
                            .addValue("cost", a.costPrice()));
        }
        Totals t = p.totals;
        jdbc.update("""
                        UPDATE purchase_invoices SET gross_amount = :gross, discount_amount = :discount,
                               taxable_amount = :taxable, cgst_amount = :cgst, sgst_amount = :sgst, igst_amount = :igst,
                               cess_amount = :cess, round_off = :roundOff, net_amount = :net
                        WHERE id = :id""",
                new MapSqlParameterSource().addValue("id", invoiceId).addValue("gross", t.gross())
                        .addValue("discount", t.discount()).addValue("taxable", t.taxable()).addValue("cgst", t.cgst())
                        .addValue("sgst", t.sgst()).addValue("igst", t.igst()).addValue("cess", t.cess())
                        .addValue("roundOff", t.roundOff()).addValue("net", t.net()));
    }

    // ------------------------------------------------------------------ helpers

    private static final class Header {
        UUID id;
        UUID storeId;
        UUID supplierId;
        UUID purchaseOrderId;
        String docNo;
        String status;
        UUID createdBy;
        UUID submittedBy;
        long version;
    }

    private Header load(AuthorizedContext header, UUID id, boolean lock) {
        Header h = jdbc.query("""
                        SELECT id, store_id, supplier_id, purchase_order_id, doc_no, status, created_by, submitted_by, version
                        FROM purchase_invoices WHERE id = :id AND organization_id = :orgId""" + (lock ? " FOR UPDATE" : ""),
                Map.of("id", id, "orgId", header.organizationId()), rs -> {
                    if (!rs.next()) {
                        return null;
                    }
                    Header x = new Header();
                    x.id = rs.getObject("id", UUID.class);
                    x.storeId = rs.getObject("store_id", UUID.class);
                    x.supplierId = rs.getObject("supplier_id", UUID.class);
                    x.purchaseOrderId = rs.getObject("purchase_order_id", UUID.class);
                    x.docNo = rs.getString("doc_no");
                    x.status = rs.getString("status");
                    x.createdBy = rs.getObject("created_by", UUID.class);
                    x.submittedBy = rs.getObject("submitted_by", UUID.class);
                    x.version = rs.getLong("version");
                    return x;
                });
        if (h == null) {
            throw BusinessException.notFound("Purchase invoice");
        }
        return h;
    }

    private static void requireStatus(Header h, String status) {
        if (!status.equals(h.status)) {
            throw PurchaseSupport.invalidStatus("Invoice", h.docNo, h.status);
        }
    }

    private static boolean isOwn(Header h, UUID userId) {
        return userId.equals(h.createdBy) || userId.equals(h.submittedBy);
    }

    static BigDecimal outstanding(String status, BigDecimal net, BigDecimal paid, BigDecimal returned) {
        if (!"POSTED".equals(status)) {
            return BigDecimal.ZERO;
        }
        BigDecimal o = net.subtract(paid).subtract(returned);
        return o.signum() < 0 ? BigDecimal.ZERO.setScale(2) : o;
    }

    private InvoiceDto toDto(AuthorizedContext storeCtx, Header h) {
        AuthorizedContext ctx = InventorySupport.withStore(storeCtx, h.storeId);
        boolean canManage = inv().can(ctx, PurchaseSupport.INVOICE_MANAGE);
        boolean canApprove = inv().can(ctx, PurchaseSupport.APPROVE);
        boolean needsApproval = inv().configBoolean(ctx, "purchase.approval_required");
        boolean selfOk = !isOwn(h, ctx.userId()) || inv().configBoolean(ctx, "purchase.allow_self_approval");
        boolean draft = "DRAFT".equals(h.status);
        boolean pending = "PENDING_APPROVAL".equals(h.status);
        Actions actions = new Actions(draft && canManage, draft && canManage, pending && canApprove && selfOk,
                pending && canApprove, (draft || pending) && (canManage || canApprove), false, needsApproval);
        int windowDays = configurationService.getInt("purchase.return_window_days", ConfigChain.of(ctx.organizationLevel()));
        LocalDate today = inv().today(ctx);

        List<InvoiceLineDto> lines = jdbc.query("""
                        SELECT l.*, p.code AS product_code, p.name AS product_name, p.strength, p.allow_loose_sale,
                               pu.code AS pack_unit_code, b.quantity_available
                        FROM purchase_invoice_lines l
                        JOIN products p ON p.id = l.product_id
                        JOIN units pu ON pu.id = p.pack_unit_id
                        LEFT JOIN stock_batches b ON b.id = l.batch_id
                        WHERE l.invoice_id = :id ORDER BY l.line_no""",
                Map.of("id", h.id), (rs, i) -> {
                    BigDecimal qty = rs.getBigDecimal("quantity");
                    BigDecimal free = rs.getBigDecimal("free_quantity");
                    BigDecimal returned = rs.getBigDecimal("returned_quantity");
                    return new InvoiceLineDto(rs.getObject("id", UUID.class), rs.getInt("line_no"),
                            rs.getObject("product_id", UUID.class), rs.getString("product_code"),
                            rs.getString("product_name"), rs.getString("strength"), rs.getString("pack_unit_code"),
                            rs.getBoolean("allow_loose_sale"), rs.getObject("po_line_id", UUID.class),
                            rs.getString("batch_no"), rs.getObject("mfg_date", LocalDate.class),
                            rs.getObject("expiry_date", LocalDate.class), rs.getBigDecimal("mrp"),
                            rs.getBigDecimal("selling_price"), qty, free, rs.getBigDecimal("rate"),
                            rs.getBigDecimal("discount_percent"), rs.getBigDecimal("gross_amount"),
                            rs.getBigDecimal("discount_amount"), rs.getBigDecimal("taxable_amount"),
                            rs.getString("hsn_code"), rs.getBigDecimal("gst_rate"), rs.getBigDecimal("cgst_amount"),
                            rs.getBigDecimal("sgst_amount"), rs.getBigDecimal("igst_amount"),
                            rs.getBigDecimal("cess_amount"), rs.getBigDecimal("line_total"),
                            rs.getBigDecimal("cost_price"), rs.getObject("batch_id", UUID.class), returned,
                            qty.add(free).subtract(returned), rs.getBigDecimal("quantity_available"));
                });

        return jdbc.query("""
                        SELECT i.*, s.name AS store_name, su.name AS supplier_name, su.gstin AS supplier_gstin,
                               po.po_no, uc.full_name AS created_name, us.full_name AS submitted_name,
                               ua.full_name AS approved_name, ur.full_name AS rejected_name, up.full_name AS posted_name,
                               ux.full_name AS cancelled_name
                        FROM purchase_invoices i
                        JOIN stores s ON s.id = i.store_id
                        JOIN suppliers su ON su.id = i.supplier_id
                        LEFT JOIN purchase_orders po ON po.id = i.purchase_order_id
                        LEFT JOIN user_profiles uc ON uc.user_id = i.created_by
                        LEFT JOIN user_profiles us ON us.user_id = i.submitted_by
                        LEFT JOIN user_profiles ua ON ua.user_id = i.approved_by
                        LEFT JOIN user_profiles ur ON ur.user_id = i.rejected_by
                        LEFT JOIN user_profiles up ON up.user_id = i.posted_by
                        LEFT JOIN user_profiles ux ON ux.user_id = i.cancelled_by
                        WHERE i.id = :id""",
                Map.of("id", h.id), rs -> {
                    rs.next();
                    String status = rs.getString("status");
                    LocalDate received = rs.getObject("received_date", LocalDate.class);
                    boolean returnAllowed = "POSTED".equals(status) && inv().can(ctx, PurchaseSupport.RETURN_MANAGE)
                            && !received.plusDays(windowDays).isBefore(today)
                            && lines.stream().anyMatch(l -> l.returnableQuantity().signum() > 0);
                    BigDecimal net = rs.getBigDecimal("net_amount");
                    BigDecimal paid = rs.getBigDecimal("paid_amount");
                    BigDecimal returned = rs.getBigDecimal("returned_amount");
                    return new InvoiceDto(rs.getObject("id", UUID.class), rs.getString("doc_no"),
                            rs.getString("supplier_invoice_no"), rs.getObject("supplier_invoice_date", LocalDate.class),
                            received, rs.getObject("due_date", LocalDate.class), rs.getString("tax_mode"), status,
                            rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                            rs.getObject("supplier_id", UUID.class), rs.getString("supplier_name"),
                            rs.getString("supplier_gstin"), rs.getObject("purchase_order_id", UUID.class),
                            rs.getString("po_no"), rs.getBigDecimal("gross_amount"), rs.getBigDecimal("discount_amount"),
                            rs.getBigDecimal("taxable_amount"), rs.getBigDecimal("cgst_amount"),
                            rs.getBigDecimal("sgst_amount"), rs.getBigDecimal("igst_amount"),
                            rs.getBigDecimal("cess_amount"), rs.getBigDecimal("round_off"), net,
                            rs.getBigDecimal("supplier_total"), paid, returned,
                            outstanding(status, net, paid, returned), rs.getString("remarks"),
                            rs.getString("created_name"), instant(rs, "created_at"), rs.getString("submitted_name"),
                            instant(rs, "submitted_at"), rs.getString("approved_name"), instant(rs, "approved_at"),
                            rs.getString("rejected_name"), instant(rs, "rejected_at"), rs.getString("rejection_reason"),
                            rs.getString("posted_name"), instant(rs, "posted_at"), rs.getString("cancelled_name"),
                            instant(rs, "cancelled_at"), returnAllowed, lines, actions, rs.getLong("version"));
                });
    }
}
