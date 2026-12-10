package com.finsure.pharmacy.sales.invoice;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.api.ApiError;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.inventory.InventorySupport;
import com.finsure.pharmacy.inventory.stock.MovementType;
import com.finsure.pharmacy.inventory.stock.StockLedgerService;
import com.finsure.pharmacy.inventory.stock.StockMath;
import com.finsure.pharmacy.inventory.stock.StockPosting;
import com.finsure.pharmacy.sales.SalesMath;
import com.finsure.pharmacy.sales.SalesMath.LineAmounts;
import com.finsure.pharmacy.sales.SalesMath.Totals;
import com.finsure.pharmacy.sales.SalesSupport;
import com.finsure.pharmacy.sales.SalesSupport.CustomerRow;
import com.finsure.pharmacy.sales.dto.SalesDtos.InvoiceDto;
import com.finsure.pharmacy.sales.dto.SalesDtos.InvoiceLineDto;
import com.finsure.pharmacy.sales.dto.SalesDtos.InvoiceListItem;
import com.finsure.pharmacy.sales.dto.SalesDtos.SaleLineRequest;
import com.finsure.pharmacy.sales.dto.SalesDtos.SaleRequest;
import com.finsure.pharmacy.sales.dto.SalesDtos.Seller;
import com.finsure.pharmacy.sales.dto.SalesDtos.TaxSummary;
import com.finsure.pharmacy.sales.dto.SalesDtos.TenderDto;
import com.finsure.pharmacy.sales.dto.SalesDtos.TenderRequest;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.finsure.pharmacy.common.MasterDataSupport.text;
import static com.finsure.pharmacy.sales.SalesSupport.instant;

/**
 * Counter billing. {@link #create} is the single sales posting transaction of spec §16: it
 * validates the store, products, batches (expiry, FEFO), discounts, prescription and tenders,
 * calculates GST, creates the invoice, its lines and tenders, posts SALE movements through
 * {@link StockLedgerService} (whose locks prevent overselling) and the credit part to the
 * customer ledger — all or nothing. A repeated clientRequestId returns the invoice already posted.
 */
@Service
@RequiredArgsConstructor
public class SalesInvoiceService {

    static final String REFERENCE_TYPE = "SALES_INVOICE";

    private final SalesSupport support;
    private final StockLedgerService ledger;
    private final NamedParameterJdbcTemplate jdbc;

    private InventorySupport inv() {
        return support.inventory();
    }

    // ------------------------------------------------------------------ posting

    @Transactional
    public InvoiceDto create(SaleRequest r) {
        AuthorizedContext ctx = inv().requireStoreHeader(SalesSupport.CREATE);
        UUID existing = jdbc.query("SELECT id FROM sales_invoices WHERE store_id = :storeId AND client_request_id = :rid",
                Map.of("storeId", ctx.storeId(), "rid", r.clientRequestId()),
                rs -> rs.next() ? rs.getObject("id", UUID.class) : null);
        if (existing != null) {
            return toDto(ctx, existing);
        }
        LocalDate today = inv().today(ctx);
        boolean usesCredit = r.payments().stream().anyMatch(p -> "CREDIT".equals(p.mode()));

        CustomerRow customer = null;
        if (r.customerId() != null) {
            customer = support.customer(ctx, r.customerId(), usesCredit);
            if (!"ACTIVE".equals(customer.status())) {
                throw BusinessException.badRequest("INACTIVE_REFERENCE", "customerId", "The customer is inactive");
            }
        }
        String storeState = support.storeState(ctx);
        String gstScheme = support.storeGstScheme(ctx);
        boolean chargesGst = SalesSupport.chargesGst(gstScheme);
        boolean inter = chargesGst && customer != null && customer.gstin() != null && customer.stateCode() != null
                && storeState != null && !customer.stateCode().equals(storeState);
        String placeOfSupply = inter ? customer.stateCode() : storeState;
        String pricingMode = support.config(ctx, "billing.pricing_mode");
        boolean inclusive = !"TAX_EXCLUSIVE".equals(pricingMode);
        BigDecimal maxDiscount = new BigDecimal(support.config(ctx, "billing.max_discount_percent"));
        boolean fefo = !"MANUAL".equals(support.config(ctx, "inventory.batch_selection"));

        List<Line> lines = new ArrayList<>();
        boolean rxNeeded = false;
        for (int i = 0; i < r.lines().size(); i++) {
            Line line = line(ctx, r.lines().get(i), "lines." + i + ".", today, maxDiscount, inclusive, !inter, chargesGst);
            rxNeeded |= line.prescriptionRequired;
            lines.add(line);
        }
        if (rxNeeded && !r.prescriptionConfirmed()) {
            throw BusinessException.badRequest("PRESCRIPTION_REQUIRED", "prescriptionConfirmed",
                    "Confirm that you have seen the prescription for the scheduled medicines");
        }
        if (fefo) {
            checkFefo(ctx, lines, today);
        }
        Totals totals = SalesMath.totals(lines.stream().map(l -> l.amounts).toList(),
                support.config(ctx, "billing.round_off_rule"));

        // Tenders
        Set<String> enabled = support.paymentMethods(ctx);
        BigDecimal tendered = BigDecimal.ZERO;
        BigDecimal credit = BigDecimal.ZERO;
        for (int i = 0; i < r.payments().size(); i++) {
            TenderRequest t = r.payments().get(i);
            if (!enabled.contains(t.mode())) {
                throw BusinessException.badRequest("PAYMENT_METHOD_DISABLED", "payments." + i + ".mode",
                        "This payment method is not enabled at the store");
            }
            tendered = tendered.add(t.amount());
            if ("CREDIT".equals(t.mode())) {
                credit = credit.add(t.amount());
            }
        }
        if (tendered.compareTo(totals.net()) != 0) {
            String message = "The payments (" + tendered + ") must equal the bill amount " + totals.net();
            throw new BusinessException(HttpStatus.BAD_REQUEST, "PAYMENT_MISMATCH", message,
                    List.of(new ApiError.FieldError("payments", message)));
        }
        if (credit.signum() > 0) {
            if (customer == null) {
                throw BusinessException.badRequest("CUSTOMER_REQUIRED", "customerId", "Choose the customer for a credit sale");
            }
            if (!Boolean.parseBoolean(support.config(ctx, "billing.credit_sales_enabled"))) {
                throw BusinessException.badRequest("CREDIT_DISABLED", "payments", "Credit sales are turned off for this store");
            }
            inv().requireAtStore(ctx, ctx.storeId(), SalesSupport.CREDIT);
            BigDecimal balance = support.balance(customer);
            if (balance.add(credit).compareTo(customer.creditLimit()) > 0) {
                BigDecimal available = customer.creditLimit().subtract(balance).max(BigDecimal.ZERO);
                throw new BusinessException(HttpStatus.CONFLICT, "CREDIT_LIMIT_EXCEEDED",
                        customer.name() + " can take " + available + " more on credit (limit " + customer.creditLimit()
                                + ", owes " + balance + ")",
                        List.of(new ApiError.FieldError("payments", "Credit available: " + available)));
            }
        }

        UUID id = UUID.randomUUID();
        String invoiceNo = support.nextInvoiceNumber(ctx, today);
        String customerName = text(r.customerName()) != null ? text(r.customerName()) : customer == null ? null : customer.name();
        String customerMobile = text(r.customerMobile()) != null ? text(r.customerMobile()) : customer == null ? null : customer.mobile();
        jdbc.update("""
                        INSERT INTO sales_invoices (id, tenant_id, organization_id, store_id, invoice_no, invoice_date,
                            client_request_id, customer_id, customer_name, customer_mobile, customer_gstin, place_of_supply,
                            tax_mode, gst_scheme, pricing_mode, prescription_confirmed, gross_amount, discount_amount, taxable_amount,
                            cgst_amount, sgst_amount, igst_amount, cess_amount, round_off, net_amount, paid_amount,
                            credit_amount, remarks, created_by)
                        VALUES (:id, :tenantId, :orgId, :storeId, :no, :today, :rid, :customerId, :customerName,
                            :customerMobile, :gstin, :pos, :taxMode, :gstScheme, :pricingMode, :rx, :gross, :discount, :taxable, :cgst,
                            :sgst, :igst, :cess, :roundOff, :net, :paid, :credit, :remarks, :userId)""",
                new MapSqlParameterSource().addValue("id", id).addValue("tenantId", ctx.tenantId())
                        .addValue("orgId", ctx.organizationId()).addValue("storeId", ctx.storeId())
                        .addValue("no", invoiceNo).addValue("today", today).addValue("rid", r.clientRequestId())
                        .addValue("customerId", customer == null ? null : customer.id(), Types.OTHER)
                        .addValue("customerName", customerName, Types.VARCHAR)
                        .addValue("customerMobile", customerMobile, Types.VARCHAR)
                        .addValue("gstin", customer == null ? null : customer.gstin(), Types.VARCHAR)
                        .addValue("pos", placeOfSupply, Types.VARCHAR).addValue("taxMode", inter ? "INTER" : "INTRA")
                        .addValue("gstScheme", gstScheme)
                        .addValue("pricingMode", inclusive ? "TAX_INCLUSIVE" : "TAX_EXCLUSIVE")
                        .addValue("rx", r.prescriptionConfirmed() && rxNeeded)
                        .addValue("gross", totals.gross()).addValue("discount", totals.discount())
                        .addValue("taxable", totals.taxable()).addValue("cgst", totals.cgst())
                        .addValue("sgst", totals.sgst()).addValue("igst", totals.igst()).addValue("cess", totals.cess())
                        .addValue("roundOff", totals.roundOff()).addValue("net", totals.net())
                        .addValue("paid", totals.net().subtract(credit)).addValue("credit", credit)
                        .addValue("remarks", text(r.remarks()), Types.VARCHAR).addValue("userId", ctx.userId()));

        List<StockPosting.Line> stock = new ArrayList<>();
        int no = 1;
        for (Line l : lines) {
            UUID lineId = UUID.randomUUID();
            LineAmounts a = l.amounts;
            jdbc.update("""
                            INSERT INTO sales_invoice_lines (id, invoice_id, organization_id, line_no, product_id, batch_id,
                                quantity, mrp, unit_price, discount_percent, gross_amount, discount_amount, taxable_amount,
                                hsn_code, tax_category_id, gst_rate, cess_rate, cgst_amount, sgst_amount, igst_amount,
                                cess_amount, line_total, cost_price, schedule, manual_batch)
                            VALUES (:id, :invoiceId, :orgId, :no, :productId, :batchId, :qty, :mrp, :price, :disc, :gross,
                                :discount, :taxable, :hsn, :taxId, :gst, :cessRate, :cgst, :sgst, :igst, :cess, :total,
                                :cost, :schedule, :manual)""",
                    new MapSqlParameterSource().addValue("id", lineId).addValue("invoiceId", id)
                            .addValue("orgId", ctx.organizationId()).addValue("no", no++)
                            .addValue("productId", l.productId).addValue("batchId", l.batchId)
                            .addValue("qty", l.quantity).addValue("mrp", l.mrp).addValue("price", l.price)
                            .addValue("disc", l.discountPercent).addValue("gross", a.gross())
                            .addValue("discount", a.discount()).addValue("taxable", a.taxable())
                            .addValue("hsn", l.hsn).addValue("taxId", l.taxCategoryId).addValue("gst", l.gstRate)
                            .addValue("cessRate", l.cessRate).addValue("cgst", a.cgst()).addValue("sgst", a.sgst())
                            .addValue("igst", a.igst()).addValue("cess", a.cess()).addValue("total", a.total())
                            .addValue("cost", l.cost).addValue("schedule", l.schedule).addValue("manual", l.manual));
            stock.add(StockPosting.Line.change(ctx.storeId(), l.batchId, l.quantity.negate(), MovementType.SALE, lineId,
                    "Sale " + invoiceNo));
        }
        for (TenderRequest t : r.payments()) {
            jdbc.update("""
                            INSERT INTO sales_invoice_payments (invoice_id, organization_id, mode, amount, reference)
                            VALUES (:invoiceId, :orgId, :mode, :amount, :reference)""",
                    new MapSqlParameterSource().addValue("invoiceId", id).addValue("orgId", ctx.organizationId())
                            .addValue("mode", t.mode()).addValue("amount", t.amount())
                            .addValue("reference", text(t.reference()), Types.VARCHAR));
        }
        ledger.post(new StockPosting(ctx.tenantId(), ctx.organizationId(), ctx.userId(), REFERENCE_TYPE, id, invoiceNo,
                today, stock));
        if (credit.signum() > 0) {
            support.ledger(ctx, ctx.storeId(), customer.id(), today, "INVOICE", credit, BigDecimal.ZERO, REFERENCE_TYPE,
                    id, invoiceNo, "Credit sale");
        }
        support.audit(ctx, ctx.storeId(), "sales_invoice", id, "SALES_INVOICE_POSTED",
                Map.of("invoiceNo", invoiceNo, "netAmount", totals.net(), "credit", credit));
        return toDto(ctx, id);
    }

    private static final class Line {
        UUID productId;
        UUID batchId;
        String batchNo;
        LocalDate expiry;
        BigDecimal quantity;
        BigDecimal mrp;
        BigDecimal price;
        BigDecimal cost;
        BigDecimal discountPercent;
        String hsn;
        UUID taxCategoryId;
        BigDecimal gstRate;
        BigDecimal cessRate;
        String schedule;
        boolean prescriptionRequired;
        boolean manual;
        String field;
        LineAmounts amounts;
    }

    private Line line(AuthorizedContext ctx, SaleLineRequest r, String f, LocalDate today, BigDecimal maxDiscount,
                      boolean inclusive, boolean intra, boolean chargesGst) {
        Map<String, Object> p = jdbc.query("""
                        SELECT p.status, p.hsn_code, p.schedule, p.prescription_required, p.tax_category_id,
                               t.tax_type, t.gst_rate, t.cess_rate, coalesce(sps.is_active, TRUE) AS sold_here
                        FROM products p JOIN tax_categories t ON t.id = p.tax_category_id
                        LEFT JOIN store_product_settings sps ON sps.product_id = p.id AND sps.store_id = :storeId
                        WHERE p.id = :id AND p.organization_id = :orgId""",
                Map.of("id", r.productId(), "orgId", ctx.organizationId(), "storeId", ctx.storeId()), rs -> {
                    if (!rs.next()) {
                        return null;
                    }
                    Map<String, Object> m = new HashMap<>();
                    m.put("status", rs.getString("status"));
                    m.put("hsn", rs.getString("hsn_code"));
                    m.put("schedule", rs.getString("schedule"));
                    m.put("rx", rs.getBoolean("prescription_required"));
                    m.put("tax", rs.getObject("tax_category_id", UUID.class));
                    // Composition and unregistered stores collect no tax: the whole price is the value of supply.
                    boolean taxable = chargesGst && "TAXABLE".equals(rs.getString("tax_type"));
                    m.put("gst", taxable ? rs.getBigDecimal("gst_rate") : BigDecimal.ZERO);
                    m.put("cess", taxable ? rs.getBigDecimal("cess_rate") : BigDecimal.ZERO);
                    m.put("soldHere", rs.getBoolean("sold_here"));
                    return m;
                });
        if (p == null) {
            throw BusinessException.badRequest("INVALID_REFERENCE", f + "productId", "Product not found");
        }
        if (!"ACTIVE".equals(p.get("status")) || !(Boolean) p.get("soldHere")) {
            throw BusinessException.badRequest("NOT_SOLD_HERE", f + "productId", "This product is not sold at this store");
        }
        Map<String, Object> b = jdbc.query("""
                        SELECT store_id, product_id, batch_no, expiry_date, mrp, selling_price, cost_price
                        FROM stock_batches WHERE id = :id AND organization_id = :orgId""",
                Map.of("id", r.batchId(), "orgId", ctx.organizationId()), rs -> {
                    if (!rs.next()) {
                        return null;
                    }
                    Map<String, Object> m = new HashMap<>();
                    m.put("store", rs.getObject("store_id", UUID.class));
                    m.put("product", rs.getObject("product_id", UUID.class));
                    m.put("batchNo", rs.getString("batch_no"));
                    m.put("expiry", rs.getObject("expiry_date", LocalDate.class));
                    m.put("mrp", rs.getBigDecimal("mrp"));
                    m.put("price", rs.getBigDecimal("selling_price"));
                    m.put("cost", rs.getBigDecimal("cost_price"));
                    return m;
                });
        if (b == null || !ctx.storeId().equals(b.get("store")) || !r.productId().equals(b.get("product"))) {
            throw BusinessException.badRequest("INVALID_REFERENCE", f + "batchId", "Batch not found for this product");
        }
        if (((LocalDate) b.get("expiry")).isBefore(today)) {
            throw BusinessException.badRequest("BATCH_EXPIRED", f + "batchId",
                    "Batch " + b.get("batchNo") + " has expired and can't be sold");
        }
        if (!StockMath.isWhole(r.quantity())) {
            throw BusinessException.badRequest("QUANTITY_NOT_WHOLE", f + "quantity", "Sell whole packs");
        }
        BigDecimal discount = r.discountPercent() == null ? BigDecimal.ZERO : r.discountPercent();
        if (discount.compareTo(maxDiscount) > 0 && !inv().can(ctx, SalesSupport.DISCOUNT_OVERRIDE)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "DISCOUNT_NOT_ALLOWED",
                    "Discounts above " + maxDiscount.stripTrailingZeros().toPlainString() + "% need a manager",
                    List.of(new ApiError.FieldError(f + "discountPercent", "At most " + maxDiscount.stripTrailingZeros().toPlainString() + "%")));
        }
        Line l = new Line();
        l.productId = r.productId();
        l.batchId = r.batchId();
        l.batchNo = (String) b.get("batchNo");
        l.expiry = (LocalDate) b.get("expiry");
        l.quantity = r.quantity();
        l.mrp = (BigDecimal) b.get("mrp");
        l.price = ((BigDecimal) b.get("price")).min(l.mrp);
        l.cost = (BigDecimal) b.get("cost");
        l.discountPercent = discount;
        l.hsn = (String) p.get("hsn");
        l.taxCategoryId = (UUID) p.get("tax");
        l.gstRate = (BigDecimal) p.get("gst");
        l.cessRate = (BigDecimal) p.get("cess");
        l.schedule = (String) p.get("schedule");
        l.prescriptionRequired = (Boolean) p.get("rx");
        l.field = f;
        l.amounts = SalesMath.line(l.quantity, l.price, discount, l.gstRate, l.cessRate, inclusive, intra);
        return l;
    }

    /**
     * FEFO: a line may use a batch only when every saleable batch of the product that expires
     * earlier is used up by this bill. Otherwise the line is a manual choice, which needs
     * SALES_BATCH_OVERRIDE.
     */
    private void checkFefo(AuthorizedContext ctx, List<Line> lines, LocalDate today) {
        Map<UUID, Map<UUID, BigDecimal>> takenByProduct = new LinkedHashMap<>();
        for (Line l : lines) {
            takenByProduct.computeIfAbsent(l.productId, k -> new HashMap<>()).merge(l.batchId, l.quantity, BigDecimal::add);
        }
        boolean canOverride = inv().can(ctx, SalesSupport.BATCH_OVERRIDE);
        for (Line l : lines) {
            Map<UUID, BigDecimal> taken = takenByProduct.get(l.productId);
            List<Map<String, Object>> earlier = jdbc.queryForList("""
                            SELECT id, quantity_available FROM stock_batches
                            WHERE store_id = :storeId AND product_id = :productId AND quantity_available > 0
                              AND expiry_date >= :today AND expiry_date < :expiry""",
                    new MapSqlParameterSource().addValue("storeId", ctx.storeId()).addValue("productId", l.productId)
                            .addValue("today", today).addValue("expiry", l.expiry));
            boolean skipped = earlier.stream().anyMatch(e -> ((BigDecimal) e.get("quantity_available"))
                    .compareTo(taken.getOrDefault((UUID) e.get("id"), BigDecimal.ZERO)) > 0);
            if (skipped) {
                if (!canOverride) {
                    throw new BusinessException(HttpStatus.FORBIDDEN, "MANUAL_BATCH_NOT_ALLOWED",
                            "Batch " + l.batchNo + " isn't the first to expire; sell the earlier batch first",
                            List.of(new ApiError.FieldError(l.field + "batchId", "Sell the earlier batch first")));
                }
                l.manual = true;
            }
        }
    }

    // ------------------------------------------------------------------ reads

    @Transactional(readOnly = true)
    public PageResponse<InvoiceListItem> list(String query, LocalDate from, LocalDate to, UUID customerId, String mode,
                                              boolean creditOnly, UUID storeId, int page, int size) {
        AuthorizedContext header = inv().headerContext();
        Set<UUID> stores = inv().storesWith(header, SalesSupport.VIEW, storeId);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", header.organizationId()).addValue("stores", stores)
                .addValue("q", MasterDataSupport.like(query), Types.VARCHAR)
                .addValue("from", from, Types.DATE).addValue("to", to, Types.DATE)
                .addValue("customerId", customerId, Types.OTHER).addValue("mode", text(mode), Types.VARCHAR)
                .addValue("credit", creditOnly)
                .addValue("limit", safeSize).addValue("offset", (long) safePage * safeSize);
        String fromSql = """
                 FROM sales_invoices i JOIN stores s ON s.id = i.store_id
                 LEFT JOIN user_profiles up ON up.user_id = i.created_by
                WHERE i.organization_id = :orgId AND i.store_id IN (:stores)
                  AND (CAST(:from AS date) IS NULL OR i.invoice_date >= CAST(:from AS date))
                  AND (CAST(:to AS date) IS NULL OR i.invoice_date <= CAST(:to AS date))
                  AND (CAST(:customerId AS uuid) IS NULL OR i.customer_id = CAST(:customerId AS uuid))
                  AND (CAST(:mode AS varchar) IS NULL OR EXISTS (SELECT 1 FROM sales_invoice_payments sp
                       WHERE sp.invoice_id = i.id AND sp.mode = CAST(:mode AS varchar)))
                  AND (NOT :credit OR i.credit_amount - i.received_amount - i.credited_amount > 0)
                  AND (CAST(:q AS varchar) IS NULL OR lower(i.invoice_no) LIKE CAST(:q AS varchar)
                       OR lower(coalesce(i.customer_name, '')) LIKE CAST(:q AS varchar)
                       OR coalesce(i.customer_mobile, '') LIKE CAST(:q AS varchar))
                """;
        Long total = jdbc.queryForObject("SELECT count(*) " + fromSql, params, Long.class);
        List<InvoiceListItem> items = jdbc.query("""
                        SELECT i.*, s.name AS store_name, up.full_name AS created_name,
                               (SELECT string_agg(DISTINCT sp.mode, ', ') FROM sales_invoice_payments sp
                                WHERE sp.invoice_id = i.id) AS modes,
                               (SELECT count(*) FROM sales_invoice_lines l WHERE l.invoice_id = i.id) AS line_count
                        """ + fromSql + " ORDER BY i.created_at DESC LIMIT :limit OFFSET :offset",
                params, (rs, i) -> new InvoiceListItem(rs.getObject("id", UUID.class), rs.getString("invoice_no"),
                        rs.getObject("invoice_date", LocalDate.class), instant(rs, "created_at"),
                        rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                        rs.getObject("customer_id", UUID.class), rs.getString("customer_name"),
                        rs.getString("customer_mobile"), rs.getBigDecimal("net_amount"),
                        rs.getBigDecimal("credit_amount"),
                        rs.getBigDecimal("credit_amount").subtract(rs.getBigDecimal("received_amount"))
                                .subtract(rs.getBigDecimal("credited_amount")),
                        rs.getBigDecimal("returned_amount"), rs.getString("modes"), rs.getInt("line_count"),
                        rs.getString("created_name")));
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public InvoiceDto get(UUID id) {
        AuthorizedContext header = inv().headerContext();
        UUID storeId = jdbc.query("SELECT store_id FROM sales_invoices WHERE id = :id AND organization_id = :orgId",
                Map.of("id", id, "orgId", header.organizationId()), rs -> rs.next() ? rs.getObject(1, UUID.class) : null);
        if (storeId == null || (header.storeId() != null && !header.storeId().equals(storeId))) {
            throw BusinessException.notFound("Sales invoice");
        }
        AuthorizedContext ctx = inv().storeContext(header, storeId);
        if (!inv().can(ctx, SalesSupport.VIEW)) {
            throw BusinessException.notFound("Sales invoice");
        }
        return toDto(ctx, id);
    }

    InvoiceDto toDto(AuthorizedContext storeCtx, UUID id) {
        List<InvoiceLineDto> lines = jdbc.query("""
                        SELECT l.*, p.code AS product_code, p.name AS product_name, p.strength, pu.code AS pack_unit,
                               b.batch_no, b.expiry_date
                        FROM sales_invoice_lines l JOIN products p ON p.id = l.product_id
                        JOIN units pu ON pu.id = p.pack_unit_id JOIN stock_batches b ON b.id = l.batch_id
                        WHERE l.invoice_id = :id ORDER BY l.line_no""",
                Map.of("id", id), (rs, i) -> new InvoiceLineDto(rs.getObject("id", UUID.class), rs.getInt("line_no"),
                        rs.getObject("product_id", UUID.class), rs.getString("product_code"),
                        rs.getString("product_name"), rs.getString("strength"), rs.getString("pack_unit"),
                        rs.getObject("batch_id", UUID.class), rs.getString("batch_no"),
                        rs.getObject("expiry_date", LocalDate.class), rs.getBigDecimal("quantity"),
                        rs.getBigDecimal("mrp"), rs.getBigDecimal("unit_price"), rs.getBigDecimal("discount_percent"),
                        rs.getBigDecimal("gross_amount"), rs.getBigDecimal("discount_amount"),
                        rs.getBigDecimal("taxable_amount"), rs.getString("hsn_code"), rs.getBigDecimal("gst_rate"),
                        rs.getBigDecimal("cgst_amount"), rs.getBigDecimal("sgst_amount"),
                        rs.getBigDecimal("igst_amount"), rs.getBigDecimal("cess_amount"),
                        rs.getBigDecimal("line_total"), rs.getString("schedule"), rs.getBoolean("manual_batch"),
                        rs.getBigDecimal("returned_quantity"),
                        rs.getBigDecimal("quantity").subtract(rs.getBigDecimal("returned_quantity"))));
        List<TenderDto> payments = jdbc.query(
                "SELECT mode, amount, reference FROM sales_invoice_payments WHERE invoice_id = :id ORDER BY mode",
                Map.of("id", id), (rs, i) -> new TenderDto(rs.getString("mode"), rs.getBigDecimal("amount"),
                        rs.getString("reference")));
        List<TaxSummary> taxes = jdbc.query("""
                        SELECT hsn_code, gst_rate, sum(taxable_amount) AS taxable, sum(cgst_amount) AS cgst,
                               sum(sgst_amount) AS sgst, sum(igst_amount) AS igst, sum(cess_amount) AS cess
                        FROM sales_invoice_lines WHERE invoice_id = :id GROUP BY hsn_code, gst_rate
                        ORDER BY hsn_code, gst_rate""",
                Map.of("id", id), (rs, i) -> new TaxSummary(rs.getString("hsn_code"), rs.getBigDecimal("gst_rate"),
                        rs.getBigDecimal("taxable"), rs.getBigDecimal("cgst"), rs.getBigDecimal("sgst"),
                        rs.getBigDecimal("igst"), rs.getBigDecimal("cess")));
        AuthorizedContext ctx = storeCtx;
        int window = Integer.parseInt(support.config(ctx, "billing.return_window_days"));
        LocalDate today = inv().today(ctx);
        boolean canReturn = inv().can(ctx, SalesSupport.RETURN);
        String printFormat = support.config(ctx, "billing.print_format");
        return jdbc.query("""
                        SELECT i.*, s.name AS store_name, s.code AS store_code, s.address_line1, s.address_line2, s.city,
                               s.pincode, s.phone, s.drug_license_number, s.state_code AS store_state,
                               s.gst_legal_name, o.legal_name, o.name AS org_name, s.gstin,
                               c.code AS customer_code, up.full_name AS created_name
                        FROM sales_invoices i
                        JOIN stores s ON s.id = i.store_id
                        JOIN organizations o ON o.id = i.organization_id
                        LEFT JOIN customers c ON c.id = i.customer_id
                        LEFT JOIN user_profiles up ON up.user_id = i.created_by
                        WHERE i.id = :id""",
                Map.of("id", id), rs -> {
                    rs.next();
                    String address = String.join(", ", java.util.stream.Stream.of(rs.getString("address_line1"),
                            rs.getString("address_line2"), rs.getString("city"), rs.getString("pincode"))
                            .filter(v -> v != null && !v.isBlank()).toList());
                    Seller seller = new Seller(rs.getString("store_name"), rs.getString("store_code"), address,
                            rs.getString("phone"), rs.getString("drug_license_number"),
                            firstText(rs.getString("gst_legal_name"), rs.getString("legal_name"), rs.getString("org_name")),
                            "UNREGISTERED".equals(rs.getString("gst_scheme")) ? null : rs.getString("gstin"),
                            rs.getString("gstin") != null ? rs.getString("gstin").substring(0, 2) : rs.getString("store_state"));
                    LocalDate date = rs.getObject("invoice_date", LocalDate.class);
                    BigDecimal credit = rs.getBigDecimal("credit_amount");
                    BigDecimal received = rs.getBigDecimal("received_amount");
                    BigDecimal credited = rs.getBigDecimal("credited_amount");
                    boolean returnAllowed = canReturn && !date.plusDays(window).isBefore(today)
                            && lines.stream().anyMatch(l -> l.returnableQuantity().signum() > 0);
                    return new InvoiceDto(id, rs.getString("invoice_no"), date, instant(rs, "created_at"),
                            rs.getObject("store_id", UUID.class), seller, rs.getObject("customer_id", UUID.class),
                            rs.getString("customer_code"), rs.getString("customer_name"),
                            rs.getString("customer_mobile"), rs.getString("customer_gstin"),
                            rs.getString("place_of_supply"), rs.getString("tax_mode"), rs.getString("gst_scheme"),
                            rs.getString("pricing_mode"),
                            rs.getBoolean("prescription_confirmed"), rs.getBigDecimal("gross_amount"),
                            rs.getBigDecimal("discount_amount"), rs.getBigDecimal("taxable_amount"),
                            rs.getBigDecimal("cgst_amount"), rs.getBigDecimal("sgst_amount"),
                            rs.getBigDecimal("igst_amount"), rs.getBigDecimal("cess_amount"),
                            rs.getBigDecimal("round_off"), rs.getBigDecimal("net_amount"),
                            rs.getBigDecimal("paid_amount"), credit, received, credited,
                            rs.getBigDecimal("returned_amount"), credit.subtract(received).subtract(credited),
                            rs.getString("remarks"), rs.getString("created_name"), printFormat, returnAllowed, lines,
                            payments, taxes, rs.getLong("version"));
                });
    }

    private static String firstText(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }
}
