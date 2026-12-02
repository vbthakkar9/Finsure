package com.finsure.pharmacy.inventory.report;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.inventory.InventorySupport;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.BatchDto;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.ExpiryBucket;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.ExpiryReport;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.MovementDto;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.ReorderItem;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.StockItem;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.ValuationItem;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.ValuationReport;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.ValuationTotals;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.finsure.pharmacy.common.MasterDataSupport.text;

/**
 * Read-only stock views: balances, batches, the stock ledger, expiry, reorder suggestions and
 * valuation. Results cover the header store, or at organization level every accessible store
 * where the user holds the permission. A batch counts as expired when its expiry date is before
 * the store's today.
 */
@Service
@RequiredArgsConstructor
public class InventoryQueryService {

    public static final List<String> EXPIRY_BUCKETS = List.of("EXPIRED", "D30", "D60", "D90", "ALERT");

    private final InventorySupport support;
    private final NamedParameterJdbcTemplate jdbc;

    // ------------------------------------------------------------------ stock

    @Transactional(readOnly = true)
    public PageResponse<StockItem> stock(String query, UUID categoryId, String filter, UUID storeId, int page, int size) {
        AuthorizedContext header = support.headerContext();
        Set<UUID> stores = support.storesWith(header, InventorySupport.VIEW, storeId);
        boolean showCost = canAll(header, stores, InventorySupport.VALUATION_VIEW);
        LocalDate today = today(header, stores);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        String f = text(filter);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", header.organizationId()).addValue("stores", stores).addValue("today", today)
                .addValue("q", MasterDataSupport.like(query), Types.VARCHAR)
                .addValue("categoryId", categoryId, Types.OTHER)
                .addValue("limit", safeSize).addValue("offset", (long) safePage * safeSize);
        String base = """
                SELECT sb.store_id, s.name AS store_name, sb.product_id, p.code, p.name, p.strength, pu.code AS pack_unit,
                       sb.quantity, sb.avg_cost,
                       coalesce(x.saleable, 0) AS saleable, coalesce(x.expired, 0) AS expired,
                       coalesce(x.batches, 0) AS batches, x.nearest_expiry,
                       sps.min_stock, sps.reorder_level
                FROM stock_balances sb
                JOIN stores s ON s.id = sb.store_id
                JOIN products p ON p.id = sb.product_id
                JOIN units pu ON pu.id = p.pack_unit_id
                LEFT JOIN product_categories c ON c.id = p.category_id
                LEFT JOIN store_product_settings sps ON sps.store_id = sb.store_id AND sps.product_id = sb.product_id
                LEFT JOIN LATERAL (
                    SELECT sum(b.quantity_available) FILTER (WHERE b.expiry_date >= :today) AS saleable,
                           sum(b.quantity_available) FILTER (WHERE b.expiry_date < :today) AS expired,
                           count(*) FILTER (WHERE b.quantity_available > 0) AS batches,
                           min(b.expiry_date) FILTER (WHERE b.quantity_available > 0 AND b.expiry_date >= :today) AS nearest_expiry
                    FROM stock_batches b WHERE b.store_id = sb.store_id AND b.product_id = sb.product_id
                ) x ON TRUE
                WHERE sb.organization_id = :orgId AND sb.store_id IN (:stores)
                  AND (CAST(:q AS varchar) IS NULL OR lower(p.name) LIKE CAST(:q AS varchar)
                       OR lower(p.code) LIKE CAST(:q AS varchar)
                       OR lower(coalesce(p.generic_name, '')) LIKE CAST(:q AS varchar))
                  AND (CAST(:categoryId AS uuid) IS NULL OR p.category_id = CAST(:categoryId AS uuid)
                       OR c.parent_id = CAST(:categoryId AS uuid))
                """;
        String where = switch (f == null ? "ALL" : f) {
            case "IN_STOCK" -> " WHERE t.quantity > 0";
            case "ZERO" -> " WHERE t.quantity = 0";
            case "LOW" -> " WHERE (t.min_stock IS NOT NULL AND t.saleable < t.min_stock)"
                    + " OR (t.reorder_level IS NOT NULL AND t.saleable <= t.reorder_level)";
            case "EXPIRED" -> " WHERE t.expired > 0";
            case "ALL" -> "";
            default -> throw BusinessException.badRequest("INVALID_REQUEST", "Unknown filter " + f);
        };
        String sql = "SELECT * FROM (" + base + ") t" + where;
        Long total = jdbc.queryForObject("SELECT count(*) FROM (" + sql + ") n", params, Long.class);
        List<StockItem> items = jdbc.query(sql + " ORDER BY lower(t.name), t.code, t.store_name LIMIT :limit OFFSET :offset",
                params, (rs, i) -> {
                    BigDecimal qty = rs.getBigDecimal("quantity");
                    BigDecimal saleable = rs.getBigDecimal("saleable");
                    BigDecimal min = rs.getBigDecimal("min_stock");
                    BigDecimal reorder = rs.getBigDecimal("reorder_level");
                    boolean low = (min != null && saleable.compareTo(min) < 0)
                            || (reorder != null && saleable.compareTo(reorder) <= 0);
                    BigDecimal avg = rs.getBigDecimal("avg_cost");
                    return new StockItem(rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                            rs.getObject("product_id", UUID.class), rs.getString("code"), rs.getString("name"),
                            rs.getString("strength"), rs.getString("pack_unit"), qty, saleable,
                            rs.getBigDecimal("expired"), rs.getInt("batches"),
                            rs.getObject("nearest_expiry", LocalDate.class), min, reorder, low,
                            showCost ? avg : null,
                            showCost ? qty.multiply(avg).setScale(2, java.math.RoundingMode.HALF_UP) : null);
                });
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public List<BatchDto> batches(UUID productId, UUID storeId, boolean includeEmpty) {
        AuthorizedContext header = support.headerContext();
        Set<UUID> stores = support.storesWith(header, InventorySupport.VIEW, storeId);
        boolean showCost = canAll(header, stores, InventorySupport.VALUATION_VIEW);
        LocalDate today = today(header, stores);
        int alertDays = alertDays(header, stores);
        requireProduct(header, productId);
        return jdbc.query(BATCH_SELECT + """
                         WHERE b.organization_id = :orgId AND b.product_id = :productId AND b.store_id IN (:stores)
                           AND (:includeEmpty OR b.quantity_available > 0)
                         ORDER BY s.name, b.expiry_date, b.batch_no""",
                new MapSqlParameterSource().addValue("orgId", header.organizationId())
                        .addValue("productId", productId).addValue("stores", stores)
                        .addValue("includeEmpty", includeEmpty),
                (rs, i) -> batch(rs, today, alertDays, showCost));
    }

    // ------------------------------------------------------------------ ledger

    @Transactional(readOnly = true)
    public PageResponse<MovementDto> ledger(UUID productId, UUID batchId, UUID storeId, String type, LocalDate from,
                                            LocalDate to, UUID referenceId, int page, int size) {
        AuthorizedContext header = support.headerContext();
        Set<UUID> stores = support.storesWith(header, InventorySupport.VIEW, storeId);
        boolean showCost = canAll(header, stores, InventorySupport.VALUATION_VIEW);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", header.organizationId()).addValue("stores", stores)
                .addValue("productId", productId, Types.OTHER).addValue("batchId", batchId, Types.OTHER)
                .addValue("referenceId", referenceId, Types.OTHER)
                .addValue("type", text(type), Types.VARCHAR)
                .addValue("from", from, Types.DATE).addValue("to", to == null ? null : to.plusDays(1), Types.DATE)
                .addValue("limit", safeSize).addValue("offset", (long) safePage * safeSize);
        String from_ = """
                 FROM stock_movements m
                 JOIN stores s ON s.id = m.store_id
                 JOIN products p ON p.id = m.product_id
                 JOIN stock_batches b ON b.id = m.batch_id
                 LEFT JOIN user_profiles up ON up.user_id = m.created_by
                WHERE m.organization_id = :orgId AND m.store_id IN (:stores)
                  AND (CAST(:productId AS uuid) IS NULL OR m.product_id = CAST(:productId AS uuid))
                  AND (CAST(:batchId AS uuid) IS NULL OR m.batch_id = CAST(:batchId AS uuid))
                  AND (CAST(:referenceId AS uuid) IS NULL OR m.reference_id = CAST(:referenceId AS uuid))
                  AND (CAST(:type AS varchar) IS NULL OR m.movement_type = CAST(:type AS varchar))
                  AND (CAST(:from AS date) IS NULL OR m.occurred_at >= CAST(:from AS date))
                  AND (CAST(:to AS date) IS NULL OR m.occurred_at < CAST(:to AS date))
                """;
        Long total = jdbc.queryForObject("SELECT count(*) " + from_, params, Long.class);
        List<MovementDto> items = jdbc.query("""
                        SELECT m.*, s.name AS store_name, p.code AS product_code, p.name AS product_name, b.batch_no,
                               up.full_name AS created_by_name
                        """ + from_ + " ORDER BY m.seq DESC LIMIT :limit OFFSET :offset",
                params, (rs, i) -> new MovementDto(rs.getObject("id", UUID.class), rs.getLong("seq"),
                        instant(rs, "occurred_at"), rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                        rs.getObject("product_id", UUID.class), rs.getString("product_code"),
                        rs.getString("product_name"), rs.getObject("batch_id", UUID.class), rs.getString("batch_no"),
                        rs.getString("movement_type"), rs.getBigDecimal("quantity"),
                        showCost ? rs.getBigDecimal("unit_cost") : null, showCost ? rs.getBigDecimal("value") : null,
                        rs.getBigDecimal("batch_balance_after"), rs.getBigDecimal("product_balance_after"),
                        rs.getString("reference_type"), rs.getObject("reference_id", UUID.class),
                        rs.getString("reference_no"), rs.getString("reason"), rs.getString("created_by_name")));
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    // ------------------------------------------------------------------ expiry

    @Transactional(readOnly = true)
    public ExpiryReport expiry(String bucket, UUID supplierId, UUID storeId, int page, int size) {
        AuthorizedContext header = support.headerContext();
        Set<UUID> stores = support.storesWith(header, InventorySupport.VIEW, storeId);
        boolean showCost = canAll(header, stores, InventorySupport.VALUATION_VIEW);
        LocalDate today = today(header, stores);
        int alertDays = alertDays(header, stores);
        String b = text(bucket) == null ? "ALERT" : bucket;
        if (!EXPIRY_BUCKETS.contains(b)) {
            throw BusinessException.badRequest("INVALID_REQUEST", "Unknown expiry bucket " + b);
        }
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", header.organizationId()).addValue("stores", stores).addValue("today", today)
                .addValue("supplierId", supplierId, Types.OTHER);
        String scope = """
                 WHERE b.organization_id = :orgId AND b.store_id IN (:stores) AND b.quantity_available > 0
                   AND (CAST(:supplierId AS uuid) IS NULL OR b.supplier_id = CAST(:supplierId AS uuid))
                """;
        List<ExpiryBucket> buckets = new ArrayList<>();
        for (String name : EXPIRY_BUCKETS) {
            String cond = bucketCondition(name, today, alertDays, params);
            buckets.add(jdbc.query("""
                            SELECT count(*) AS n, coalesce(sum(b.quantity_available), 0) AS qty,
                                   coalesce(sum(round(b.quantity_available * b.cost_price, 2)), 0) AS value
                            FROM stock_batches b""" + scope + " AND " + cond, params,
                    rs -> {
                        rs.next();
                        return new ExpiryBucket(name, rs.getLong("n"), rs.getBigDecimal("qty"),
                                showCost ? rs.getBigDecimal("value") : null);
                    }));
        }
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        String cond = bucketCondition(b, today, alertDays, params);
        params.addValue("limit", safeSize).addValue("offset", (long) safePage * safeSize);
        Long total = jdbc.queryForObject("SELECT count(*) FROM stock_batches b" + scope + " AND " + cond, params, Long.class);
        List<BatchDto> items = jdbc.query(BATCH_SELECT + scope + " AND " + cond
                        + " ORDER BY b.expiry_date, lower(p.name), b.batch_no LIMIT :limit OFFSET :offset",
                params, (rs, i) -> batch(rs, today, alertDays, showCost));
        return new ExpiryReport(alertDays, today, buckets,
                MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total));
    }

    /** SQL condition on b.expiry_date for a bucket; D30 means expiring within 30 days (not yet expired). */
    static String bucketCondition(String bucket, LocalDate today, int alertDays, MapSqlParameterSource params) {
        int days = switch (bucket) {
            case "D30" -> 30;
            case "D60" -> 60;
            case "D90" -> 90;
            case "ALERT" -> alertDays;
            default -> 0;
        };
        if ("EXPIRED".equals(bucket)) {
            return "b.expiry_date < CAST(:today AS date)";
        }
        String key = "until" + bucket;
        params.addValue(key, today.plusDays(days));
        return "b.expiry_date >= CAST(:today AS date) AND b.expiry_date <= CAST(:" + key + " AS date)";
    }

    /** EXPIRED, NEAR (within the alert period) or OK. */
    public static String expiryStatus(LocalDate expiry, LocalDate today, int alertDays) {
        if (expiry.isBefore(today)) {
            return "EXPIRED";
        }
        return ChronoUnit.DAYS.between(today, expiry) <= alertDays ? "NEAR" : "OK";
    }

    // ------------------------------------------------------------------ reorder

    @Transactional(readOnly = true)
    public PageResponse<ReorderItem> reorder(String query, UUID storeId, int page, int size) {
        AuthorizedContext header = support.headerContext();
        Set<UUID> stores = support.storesWith(header, InventorySupport.VIEW, storeId);
        LocalDate today = today(header, stores);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", header.organizationId()).addValue("stores", stores).addValue("today", today)
                .addValue("q", MasterDataSupport.like(query), Types.VARCHAR)
                .addValue("limit", safeSize).addValue("offset", (long) safePage * safeSize);
        String sql = """
                SELECT * FROM (
                    SELECT sps.store_id, s.name AS store_name, p.id AS product_id, p.code, p.name, p.strength,
                           pu.code AS pack_unit, sps.min_stock, sps.reorder_level, sps.reorder_quantity,
                           coalesce((SELECT sum(b.quantity_available) FROM stock_batches b
                                     WHERE b.store_id = sps.store_id AND b.product_id = sps.product_id
                                       AND b.expiry_date >= CAST(:today AS date)), 0) AS saleable
                    FROM store_product_settings sps
                    JOIN stores s ON s.id = sps.store_id
                    JOIN products p ON p.id = sps.product_id
                    JOIN units pu ON pu.id = p.pack_unit_id
                    WHERE sps.organization_id = :orgId AND sps.store_id IN (:stores) AND sps.is_active
                      AND p.status = 'ACTIVE' AND (sps.min_stock IS NOT NULL OR sps.reorder_level IS NOT NULL)
                      AND (CAST(:q AS varchar) IS NULL OR lower(p.name) LIKE CAST(:q AS varchar)
                           OR lower(p.code) LIKE CAST(:q AS varchar))
                ) t
                WHERE (t.min_stock IS NOT NULL AND t.saleable < t.min_stock)
                   OR (t.reorder_level IS NOT NULL AND t.saleable <= t.reorder_level)
                """;
        Long total = jdbc.queryForObject("SELECT count(*) FROM (" + sql + ") n", params, Long.class);
        List<ReorderItem> items = jdbc.query(sql + " ORDER BY lower(t.name), t.code, t.store_name LIMIT :limit OFFSET :offset",
                params, (rs, i) -> {
                    BigDecimal saleable = rs.getBigDecimal("saleable");
                    BigDecimal min = rs.getBigDecimal("min_stock");
                    BigDecimal level = rs.getBigDecimal("reorder_level");
                    BigDecimal qty = rs.getBigDecimal("reorder_quantity");
                    return new ReorderItem(rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                            rs.getObject("product_id", UUID.class), rs.getString("code"), rs.getString("name"),
                            rs.getString("strength"), rs.getString("pack_unit"), saleable, min, level, qty,
                            suggestedQuantity(saleable, min, level, qty),
                            min != null && saleable.compareTo(min) < 0);
                });
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    /**
     * The reorder quantity when set; otherwise enough to get back above the reorder level (or the
     * minimum stock), in whole packs.
     */
    public static BigDecimal suggestedQuantity(BigDecimal saleable, BigDecimal minStock, BigDecimal reorderLevel,
                                               BigDecimal reorderQuantity) {
        if (reorderQuantity != null) {
            return reorderQuantity;
        }
        BigDecimal target = reorderLevel != null ? reorderLevel : minStock;
        if (target == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal need = target.subtract(saleable);
        if (reorderLevel != null) {
            need = need.add(BigDecimal.ONE); // strictly above the reorder level
        }
        need = need.setScale(0, java.math.RoundingMode.CEILING);
        return need.signum() < 0 ? BigDecimal.ZERO : need;
    }

    // ------------------------------------------------------------------ valuation

    @Transactional(readOnly = true)
    public ValuationReport valuation(String query, UUID storeId, int page, int size) {
        AuthorizedContext header = support.headerContext();
        Set<UUID> stores = support.storesWith(header, InventorySupport.VALUATION_VIEW, storeId);
        LocalDate today = today(header, stores);
        String method = support.configString(header.organizationLevel(), "inventory.valuation_method");
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", header.organizationId()).addValue("stores", stores).addValue("today", today)
                .addValue("q", MasterDataSupport.like(query), Types.VARCHAR)
                .addValue("limit", safeSize).addValue("offset", (long) safePage * safeSize);
        String sql = """
                SELECT sb.store_id, s.name AS store_name, p.id AS product_id, p.code, p.name, p.strength, sb.quantity,
                       sb.avg_cost, round(sb.quantity * sb.avg_cost, 2) AS wavg_value,
                       coalesce(x.fifo_value, 0) AS fifo_value, coalesce(x.expired_qty, 0) AS expired_qty,
                       coalesce(x.expired_value, 0) AS expired_value
                FROM stock_balances sb
                JOIN stores s ON s.id = sb.store_id
                JOIN products p ON p.id = sb.product_id
                LEFT JOIN LATERAL (
                    SELECT sum(round(b.quantity_available * b.cost_price, 2)) AS fifo_value,
                           sum(b.quantity_available) FILTER (WHERE b.expiry_date < CAST(:today AS date)) AS expired_qty,
                           sum(round(b.quantity_available * b.cost_price, 2))
                               FILTER (WHERE b.expiry_date < CAST(:today AS date)) AS expired_value
                    FROM stock_batches b WHERE b.store_id = sb.store_id AND b.product_id = sb.product_id
                ) x ON TRUE
                WHERE sb.organization_id = :orgId AND sb.store_id IN (:stores) AND sb.quantity <> 0
                  AND (CAST(:q AS varchar) IS NULL OR lower(p.name) LIKE CAST(:q AS varchar)
                       OR lower(p.code) LIKE CAST(:q AS varchar))
                """;
        ValuationTotals totals = jdbc.query("""
                        SELECT coalesce(sum(quantity), 0) AS qty, coalesce(sum(fifo_value), 0) AS fifo,
                               coalesce(sum(wavg_value), 0) AS wavg, coalesce(sum(expired_value), 0) AS expired
                        FROM (""" + sql + ") t", params,
                rs -> {
                    rs.next();
                    return new ValuationTotals(rs.getBigDecimal("qty"), rs.getBigDecimal("fifo"),
                            rs.getBigDecimal("wavg"), rs.getBigDecimal("expired"));
                });
        Long total = jdbc.queryForObject("SELECT count(*) FROM (" + sql + ") n", params, Long.class);
        List<ValuationItem> items = jdbc.query(sql + " ORDER BY lower(p.name), p.code, s.name LIMIT :limit OFFSET :offset",
                params, (rs, i) -> new ValuationItem(rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                        rs.getObject("product_id", UUID.class), rs.getString("code"), rs.getString("name"),
                        rs.getString("strength"), rs.getBigDecimal("quantity"), rs.getBigDecimal("avg_cost"),
                        rs.getBigDecimal("fifo_value"), rs.getBigDecimal("wavg_value"),
                        rs.getBigDecimal("expired_qty"), rs.getBigDecimal("expired_value")));
        return new ValuationReport(method, totals,
                MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total));
    }

    // ------------------------------------------------------------------ helpers

    private static final String BATCH_SELECT = """
            SELECT b.id, b.store_id, s.name AS store_name, b.product_id, b.batch_no, b.mfg_date, b.expiry_date, b.mrp,
                   b.cost_price, b.selling_price, b.supplier_id, su.name AS supplier_name, b.quantity_received,
                   b.quantity_available, b.source_type, b.created_at, p.code AS product_code, p.name AS product_name
            FROM stock_batches b
            JOIN stores s ON s.id = b.store_id
            JOIN products p ON p.id = b.product_id
            LEFT JOIN suppliers su ON su.id = b.supplier_id
            """;

    private static BatchDto batch(ResultSet rs, LocalDate today, int alertDays, boolean showCost) throws SQLException {
        LocalDate expiry = rs.getObject("expiry_date", LocalDate.class);
        return new BatchDto(rs.getObject("id", UUID.class), rs.getObject("store_id", UUID.class),
                rs.getString("store_name"), rs.getObject("product_id", UUID.class), rs.getString("product_code"),
                rs.getString("product_name"), rs.getString("batch_no"),
                rs.getObject("mfg_date", LocalDate.class), expiry, rs.getBigDecimal("mrp"),
                showCost ? rs.getBigDecimal("cost_price") : null, rs.getBigDecimal("selling_price"),
                rs.getObject("supplier_id", UUID.class), rs.getString("supplier_name"),
                rs.getBigDecimal("quantity_received"), rs.getBigDecimal("quantity_available"),
                expiryStatus(expiry, today, alertDays), ChronoUnit.DAYS.between(today, expiry),
                rs.getString("source_type"), instant(rs, "created_at"));
    }

    private void requireProduct(AuthorizedContext header, UUID productId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM products WHERE id = :id AND organization_id = :orgId",
                new MapSqlParameterSource().addValue("id", productId).addValue("orgId", header.organizationId()),
                Integer.class);
        if (n == null || n == 0) {
            throw BusinessException.notFound("Product");
        }
    }

    private boolean canAll(AuthorizedContext header, Set<UUID> stores, String permission) {
        for (UUID storeId : stores) {
            if (!support.can(InventorySupport.withStore(header, storeId), permission)) {
                return false;
            }
        }
        return true;
    }

    /** The store's today; across several stores, the organization's. */
    private LocalDate today(AuthorizedContext header, Set<UUID> stores) {
        UUID store = stores.size() == 1 ? stores.iterator().next() : null;
        return support.today(InventorySupport.withStore(header, store));
    }

    private int alertDays(AuthorizedContext header, Set<UUID> stores) {
        UUID store = stores.size() == 1 ? stores.iterator().next() : null;
        return support.configInt(InventorySupport.withStore(header, store), "inventory.expiry_alert_days");
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}
