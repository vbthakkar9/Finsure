package com.finsure.pharmacy.purchase.order;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.inventory.InventorySupport;
import com.finsure.pharmacy.inventory.stock.StockMath;
import com.finsure.pharmacy.purchase.PurchaseMath;
import com.finsure.pharmacy.purchase.PurchaseSupport;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.Actions;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.OrderDto;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.OrderLineDto;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.OrderLineRequest;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.OrderListItem;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.OrderRequest;
import lombok.RequiredArgsConstructor;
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
 * Optional purchase orders: DRAFT → ORDERED → PARTIALLY_RECEIVED / RECEIVED (by posted invoices
 * that reference the order) → CLOSED; a draft or an order with nothing received can be
 * cancelled. Orders don't move stock or money.
 */
@Service
@RequiredArgsConstructor
public class PurchaseOrderService {

    private final PurchaseSupport support;
    private final NamedParameterJdbcTemplate jdbc;

    private InventorySupport inv() {
        return support.inventory();
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderListItem> list(String status, UUID supplierId, String query, boolean openOnly, UUID storeId,
                                            int page, int size) {
        AuthorizedContext header = inv().headerContext();
        Set<UUID> stores = inv().storesWith(header, PurchaseSupport.VIEW, storeId);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", header.organizationId()).addValue("stores", stores)
                .addValue("status", text(status), Types.VARCHAR).addValue("supplierId", supplierId, Types.OTHER)
                .addValue("q", MasterDataSupport.like(query), Types.VARCHAR).addValue("open", openOnly)
                .addValue("limit", safeSize).addValue("offset", (long) safePage * safeSize);
        String from = """
                 FROM purchase_orders o JOIN stores s ON s.id = o.store_id JOIN suppliers su ON su.id = o.supplier_id
                WHERE o.organization_id = :orgId AND o.store_id IN (:stores)
                  AND (CAST(:status AS varchar) IS NULL OR o.status = CAST(:status AS varchar))
                  AND (CAST(:supplierId AS uuid) IS NULL OR o.supplier_id = CAST(:supplierId AS uuid))
                  AND (NOT :open OR o.status IN ('ORDERED', 'PARTIALLY_RECEIVED'))
                  AND (CAST(:q AS varchar) IS NULL OR lower(o.po_no) LIKE CAST(:q AS varchar)
                       OR lower(su.name) LIKE CAST(:q AS varchar))
                """;
        Long total = jdbc.queryForObject("SELECT count(*) " + from, params, Long.class);
        List<OrderListItem> items = jdbc.query("""
                        SELECT o.*, s.name AS store_name, su.name AS supplier_name,
                               (SELECT count(*) FROM purchase_order_lines l WHERE l.order_id = o.id) AS line_count
                        """ + from + " ORDER BY o.created_at DESC LIMIT :limit OFFSET :offset",
                params, (rs, i) -> new OrderListItem(rs.getObject("id", UUID.class), rs.getString("po_no"),
                        rs.getObject("po_date", LocalDate.class), rs.getObject("expected_date", LocalDate.class),
                        rs.getString("status"), rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                        rs.getObject("supplier_id", UUID.class), rs.getString("supplier_name"), rs.getInt("line_count"),
                        rs.getBigDecimal("estimated_total"), instant(rs, "created_at")));
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public OrderDto get(UUID id) {
        AuthorizedContext header = inv().headerContext();
        Header h = load(header, id, false);
        if (header.storeId() != null && !header.storeId().equals(h.storeId)) {
            throw BusinessException.notFound("Purchase order");
        }
        AuthorizedContext ctx = inv().storeContext(header, h.storeId);
        if (!inv().can(ctx, PurchaseSupport.VIEW)) {
            throw BusinessException.notFound("Purchase order");
        }
        return toDto(ctx, h);
    }

    @Transactional
    public OrderDto create(OrderRequest r) {
        AuthorizedContext ctx = inv().requireStoreHeader(PurchaseSupport.ORDER_MANAGE);
        LocalDate today = inv().today(ctx);
        support.supplier(ctx, r.supplierId(), true);
        List<Line> lines = validate(ctx, r, today);
        UUID id = UUID.randomUUID();
        String no = inv().nextNumber(ctx, "PURCHASE_ORDER", "purchase.order_prefix", today);
        jdbc.update("""
                        INSERT INTO purchase_orders (id, tenant_id, organization_id, store_id, supplier_id, po_no, po_date,
                            expected_date, remarks, created_by, updated_by)
                        VALUES (:id, :tenantId, :orgId, :storeId, :supplierId, :no, :today, :expected, :remarks, :userId, :userId)""",
                new MapSqlParameterSource().addValue("id", id).addValue("tenantId", ctx.tenantId())
                        .addValue("orgId", ctx.organizationId()).addValue("storeId", ctx.storeId())
                        .addValue("supplierId", r.supplierId()).addValue("no", no).addValue("today", today)
                        .addValue("expected", r.expectedDate(), Types.DATE)
                        .addValue("remarks", text(r.remarks()), Types.VARCHAR).addValue("userId", ctx.userId()));
        saveLines(ctx, id, lines);
        support.audit(ctx, ctx.storeId(), "purchase_order", id, "PURCHASE_ORDER_CREATED", Map.of("poNo", no));
        return toDto(ctx, load(ctx, id, false));
    }

    @Transactional
    public OrderDto update(UUID id, OrderRequest r) {
        AuthorizedContext header = inv().headerContext();
        Header h = load(header, id, true);
        AuthorizedContext ctx = inv().requireAtStore(header, h.storeId, PurchaseSupport.ORDER_MANAGE);
        requireStatus(h, Set.of("DRAFT"));
        PurchaseSupport.checkVersion(h.version, r.version(), "purchase_order", id);
        support.supplier(ctx, r.supplierId(), true);
        List<Line> lines = validate(ctx, r, inv().today(ctx));
        jdbc.update("""
                        UPDATE purchase_orders SET supplier_id = :supplierId, expected_date = :expected, remarks = :remarks,
                               updated_at = now(), updated_by = :userId, version = version + 1 WHERE id = :id""",
                new MapSqlParameterSource().addValue("id", id).addValue("supplierId", r.supplierId())
                        .addValue("expected", r.expectedDate(), Types.DATE)
                        .addValue("remarks", text(r.remarks()), Types.VARCHAR).addValue("userId", ctx.userId()));
        jdbc.update("DELETE FROM purchase_order_lines WHERE order_id = :id", Map.of("id", id));
        saveLines(ctx, id, lines);
        support.audit(ctx, h.storeId, "purchase_order", id, "PURCHASE_ORDER_UPDATED", Map.of("poNo", h.poNo));
        return toDto(ctx, load(ctx, id, false));
    }

    /** DRAFT → ORDERED (placed with the supplier). */
    @Transactional
    public OrderDto place(UUID id, Long version) {
        return transition(id, version, Set.of("DRAFT"), "ORDERED", "PURCHASE_ORDER_PLACED",
                ", ordered_at = now(), ordered_by = :userId");
    }

    /** Stops expecting the rest of an order. */
    @Transactional
    public OrderDto close(UUID id, Long version) {
        return transition(id, version, Set.of("ORDERED", "PARTIALLY_RECEIVED"), "CLOSED", "PURCHASE_ORDER_CLOSED",
                ", closed_at = now(), closed_by = :userId");
    }

    @Transactional
    public OrderDto cancel(UUID id, Long version) {
        return transition(id, version, Set.of("DRAFT", "ORDERED"), "CANCELLED", "PURCHASE_ORDER_CANCELLED", "");
    }

    private OrderDto transition(UUID id, Long version, Set<String> from, String to, String action, String extra) {
        AuthorizedContext header = inv().headerContext();
        Header h = load(header, id, true);
        AuthorizedContext ctx = inv().requireAtStore(header, h.storeId, PurchaseSupport.ORDER_MANAGE);
        requireStatus(h, from);
        PurchaseSupport.checkVersion(h.version, version, "purchase_order", id);
        if ("CANCELLED".equals(to)) {
            Integer pending = jdbc.queryForObject("""
                            SELECT count(*) FROM purchase_invoices WHERE purchase_order_id = :id
                              AND status IN ('DRAFT', 'PENDING_APPROVAL')""", Map.of("id", id), Integer.class);
            if (pending != null && pending > 0) {
                throw BusinessException.conflict("IN_USE", "An invoice against this order is still open");
            }
        }
        jdbc.update("UPDATE purchase_orders SET status = :to" + extra
                        + ", updated_at = now(), updated_by = :userId, version = version + 1 WHERE id = :id",
                Map.of("id", id, "to", to, "userId", ctx.userId()));
        support.audit(ctx, h.storeId, "purchase_order", id, action, Map.of("poNo", h.poNo));
        return toDto(ctx, load(ctx, id, false));
    }

    private record Line(OrderLineRequest r, BigDecimal free, BigDecimal rate) {
    }

    private List<Line> validate(AuthorizedContext ctx, OrderRequest r, LocalDate today) {
        if (r.expectedDate() != null && r.expectedDate().isBefore(today)) {
            throw BusinessException.badRequest("INVALID_DATE", "expectedDate", "The expected date can't be in the past");
        }
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < r.lines().size(); i++) {
            OrderLineRequest l = r.lines().get(i);
            String f = "lines." + i + ".";
            Map<String, Object> p = jdbc.query("""
                            SELECT status, allow_loose_sale, coalesce(ptr, purchase_price) AS rate
                            FROM products WHERE id = :id AND organization_id = :orgId""",
                    Map.of("id", l.productId(), "orgId", ctx.organizationId()), rs -> {
                        if (!rs.next()) {
                            return null;
                        }
                        Map<String, Object> m = new java.util.HashMap<>();
                        m.put("status", rs.getString("status"));
                        m.put("loose", rs.getBoolean("allow_loose_sale"));
                        m.put("rate", rs.getBigDecimal("rate"));
                        return m;
                    });
            if (p == null) {
                throw BusinessException.badRequest("INVALID_REFERENCE", f + "productId", "Product not found");
            }
            if (!"ACTIVE".equals(p.get("status"))) {
                throw BusinessException.badRequest("INACTIVE_REFERENCE", f + "productId", "The product is inactive");
            }
            BigDecimal free = l.freeQuantity() == null ? BigDecimal.ZERO : l.freeQuantity();
            if (!(Boolean) p.get("loose") && (!StockMath.isWhole(l.quantity()) || !StockMath.isWhole(free))) {
                throw BusinessException.badRequest("QUANTITY_NOT_WHOLE", f + "quantity", "This product is ordered in whole packs");
            }
            lines.add(new Line(l, free, l.rate() != null ? l.rate() : (BigDecimal) p.get("rate")));
        }
        return lines;
    }

    private void saveLines(AuthorizedContext ctx, UUID orderId, List<Line> lines) {
        int no = 1;
        BigDecimal total = BigDecimal.ZERO;
        for (Line l : lines) {
            jdbc.update("""
                            INSERT INTO purchase_order_lines (order_id, organization_id, line_no, product_id, quantity,
                                free_quantity, rate, remarks)
                            VALUES (:orderId, :orgId, :no, :productId, :qty, :free, :rate, :remarks)""",
                    new MapSqlParameterSource().addValue("orderId", orderId).addValue("orgId", ctx.organizationId())
                            .addValue("no", no++).addValue("productId", l.r().productId()).addValue("qty", l.r().quantity())
                            .addValue("free", l.free()).addValue("rate", l.rate(), Types.NUMERIC)
                            .addValue("remarks", text(l.r().remarks()), Types.VARCHAR));
            if (l.rate() != null) {
                total = total.add(l.r().quantity().multiply(l.rate()));
            }
        }
        jdbc.update("UPDATE purchase_orders SET estimated_total = :total WHERE id = :id",
                Map.of("total", PurchaseMath.money(total), "id", orderId));
    }

    private static final class Header {
        UUID id;
        UUID storeId;
        String poNo;
        String status;
        long version;
    }

    private Header load(AuthorizedContext header, UUID id, boolean lock) {
        Header h = jdbc.query("""
                        SELECT id, store_id, po_no, status, version FROM purchase_orders
                        WHERE id = :id AND organization_id = :orgId""" + (lock ? " FOR UPDATE" : ""),
                Map.of("id", id, "orgId", header.organizationId()), rs -> {
                    if (!rs.next()) {
                        return null;
                    }
                    Header x = new Header();
                    x.id = rs.getObject("id", UUID.class);
                    x.storeId = rs.getObject("store_id", UUID.class);
                    x.poNo = rs.getString("po_no");
                    x.status = rs.getString("status");
                    x.version = rs.getLong("version");
                    return x;
                });
        if (h == null) {
            throw BusinessException.notFound("Purchase order");
        }
        return h;
    }

    private static void requireStatus(Header h, Set<String> allowed) {
        if (!allowed.contains(h.status)) {
            throw PurchaseSupport.invalidStatus("Order", h.poNo, h.status);
        }
    }

    private OrderDto toDto(AuthorizedContext storeCtx, Header h) {
        AuthorizedContext ctx = InventorySupport.withStore(storeCtx, h.storeId);
        boolean canManage = inv().can(ctx, PurchaseSupport.ORDER_MANAGE);
        List<OrderLineDto> lines = jdbc.query("""
                        SELECT l.*, p.code AS product_code, p.name AS product_name, p.strength, pu.code AS pack_unit_code,
                               p.mrp, CASE WHEN t.tax_type = 'TAXABLE' THEN t.gst_rate ELSE 0 END AS gst_rate
                        FROM purchase_order_lines l JOIN products p ON p.id = l.product_id
                        JOIN units pu ON pu.id = p.pack_unit_id
                        JOIN tax_categories t ON t.id = p.tax_category_id
                        WHERE l.order_id = :id ORDER BY l.line_no""",
                Map.of("id", h.id), (rs, i) -> {
                    BigDecimal qty = rs.getBigDecimal("quantity");
                    BigDecimal received = rs.getBigDecimal("received_quantity");
                    BigDecimal pending = qty.subtract(received);
                    return new OrderLineDto(rs.getObject("id", UUID.class), rs.getInt("line_no"),
                            rs.getObject("product_id", UUID.class), rs.getString("product_code"),
                            rs.getString("product_name"), rs.getString("strength"), rs.getString("pack_unit_code"), qty,
                            rs.getBigDecimal("free_quantity"), rs.getBigDecimal("rate"), received,
                            pending.signum() < 0 ? BigDecimal.ZERO : pending, rs.getString("remarks"),
                            rs.getBigDecimal("mrp"), rs.getBigDecimal("gst_rate"));
                });
        boolean received = lines.stream().anyMatch(l -> l.receivedQuantity().signum() > 0);
        String status = h.status;
        Actions actions = new Actions("DRAFT".equals(status) && canManage, "DRAFT".equals(status) && canManage,
                false, false, canManage && ("DRAFT".equals(status) || ("ORDERED".equals(status) && !received)),
                canManage && Set.of("ORDERED", "PARTIALLY_RECEIVED").contains(status), false);
        return jdbc.query("""
                        SELECT o.*, s.name AS store_name, su.name AS supplier_name, uc.full_name AS created_name
                        FROM purchase_orders o JOIN stores s ON s.id = o.store_id JOIN suppliers su ON su.id = o.supplier_id
                        LEFT JOIN user_profiles uc ON uc.user_id = o.created_by WHERE o.id = :id""",
                Map.of("id", h.id), rs -> {
                    rs.next();
                    return new OrderDto(h.id, rs.getString("po_no"), rs.getObject("po_date", LocalDate.class),
                            rs.getObject("expected_date", LocalDate.class), rs.getString("status"),
                            rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                            rs.getObject("supplier_id", UUID.class), rs.getString("supplier_name"),
                            rs.getString("remarks"), rs.getBigDecimal("estimated_total"), rs.getString("created_name"),
                            instant(rs, "created_at"), instant(rs, "ordered_at"), instant(rs, "closed_at"), lines,
                            actions, rs.getLong("version"));
                });
    }
}
