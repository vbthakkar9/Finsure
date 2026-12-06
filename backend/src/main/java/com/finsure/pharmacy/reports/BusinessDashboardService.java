package com.finsure.pharmacy.reports;

import com.finsure.reporting.ReportAccess;
import com.finsure.reporting.ReportAccess.Snapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The business dashboard: sales, stock and expiry, receivables and payables (document totals,
 * not accounting), and pending work, for the selected store or consolidated across the stores
 * the user may see. Each section is present only when the user holds the permission behind it.
 */
@Service
@RequiredArgsConstructor
public class BusinessDashboardService {

    private final ReportAccess access;
    private final NamedParameterJdbcTemplate jdbc;

    public record TrendPoint(LocalDate date, BigDecimal net) {
    }

    public record Amount(String label, BigDecimal amount, long count) {
    }

    public record Sales(BigDecimal todayNet, long todayBills, BigDecimal todayReturns, BigDecimal monthNet,
                        long monthBills, BigDecimal monthAverageBill, BigDecimal monthReturns, BigDecimal monthMargin,
                        BigDecimal monthMarginPercent, BigDecimal last30, BigDecimal previous30,
                        List<TrendPoint> trend, List<Amount> paymentModes, List<Amount> topProducts) {
    }

    public record Stock(BigDecimal value, long nearExpiryBatches, BigDecimal nearExpiryMrpValue, long expiredBatches,
                        BigDecimal expiredMrpValue, long lowStock, long deadStock, int alertDays, int deadStockDays) {
    }

    public record Dues(BigDecimal outstanding, BigDecimal overdue, BigDecimal dueThisWeek, long parties) {
    }

    public record Pending(long stockApprovals, long purchaseApprovals, long myDrafts, long reorder) {
    }

    public record StoreRow(UUID storeId, String storeName, BigDecimal todayNet, BigDecimal monthNet, BigDecimal stockValue) {
    }

    public record Dashboard(LocalDate today, boolean consolidated, int storeCount, Sales sales, Stock stock,
                            Dues receivables, Dues payables, Pending pending, List<StoreRow> stores) {
    }

    @Transactional(readOnly = true)
    public Dashboard dashboard(UUID storeId) {
        Snapshot s = access.snapshot();
        if (!s.anyStoreHas("DASHBOARD_VIEW")) {
            throw new AccessDeniedException("Missing permission DASHBOARD_VIEW");
        }
        Set<UUID> all = narrowed(s.storesWith("DASHBOARD_VIEW"), storeId);
        LocalDate today = access.today(s.header(), all);
        Set<UUID> salesStores = narrowed(s.storesWith("SALES_VIEW"), storeId);
        Set<UUID> stockStores = narrowed(s.storesWith("INVENTORY_VIEW"), storeId);
        Set<UUID> costStores = narrowed(s.storesWith("INVENTORY_VALUATION_VIEW"), storeId);
        boolean salesCost = !salesStores.isEmpty() && costStores.containsAll(salesStores);
        boolean stockCost = !stockStores.isEmpty() && costStores.containsAll(stockStores);
        UUID org = s.header().organizationId();

        Sales sales = salesStores.isEmpty() ? null : sales(org, salesStores, today, salesCost);
        Stock stock = stockStores.isEmpty() ? null : stock(s, org, stockStores, today, stockCost);
        Set<UUID> custStores = narrowed(s.storesWith("CUSTOMER_LEDGER_VIEW"), storeId);
        Set<UUID> suppStores = narrowed(s.storesWith("SUPPLIER_LEDGER_VIEW"), storeId);
        Dues receivables = custStores.isEmpty() ? null : receivables(org, custStores, today);
        Dues payables = suppStores.isEmpty() ? null : payables(org, suppStores, today);
        Pending pending = pending(s, org, all, storeId, stockStores);
        List<StoreRow> rows = all.size() > 1 ? storeRows(org, all, salesStores, stockCost ? stockStores : Set.of(), today)
                : List.of();
        return new Dashboard(today, all.size() > 1, all.size(), sales, stock, receivables, payables, pending, rows);
    }

    private static Set<UUID> narrowed(Set<UUID> stores, UUID storeId) {
        if (storeId != null) {
            stores.retainAll(Set.of(storeId));
        }
        return stores;
    }

    private Sales sales(UUID org, Set<UUID> stores, LocalDate today, boolean cost) {
        LocalDate monthStart = today.withDayOfMonth(1);
        LocalDate trendStart = today.minusDays(29);
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("orgId", org).addValue("stores", stores)
                .addValue("today", today).addValue("monthStart", monthStart).addValue("trendStart", trendStart)
                .addValue("prevStart", trendStart.minusDays(30)).addValue("prevEnd", trendStart.minusDays(1));
        Map<String, Object> totals = jdbc.queryForMap("""
                SELECT coalesce(sum(net_amount) FILTER (WHERE invoice_date = :today), 0) AS today_net,
                       count(*) FILTER (WHERE invoice_date = :today) AS today_bills,
                       coalesce(sum(net_amount) FILTER (WHERE invoice_date >= :monthStart), 0) AS month_net,
                       count(*) FILTER (WHERE invoice_date >= :monthStart) AS month_bills,
                       coalesce(sum(taxable_amount) FILTER (WHERE invoice_date >= :monthStart), 0) AS month_taxable,
                       coalesce(sum(net_amount) FILTER (WHERE invoice_date >= :trendStart), 0) AS last30,
                       coalesce(sum(net_amount) FILTER (WHERE invoice_date BETWEEN :prevStart AND :prevEnd), 0) AS prev30
                FROM sales_invoices
                WHERE organization_id = :orgId AND store_id IN (:stores) AND invoice_date >= least(:monthStart, :prevStart)
                  AND invoice_date <= :today""", p);
        Map<String, Object> returns = jdbc.queryForMap("""
                SELECT coalesce(sum(net_amount) FILTER (WHERE return_date = :today), 0) AS today,
                       coalesce(sum(net_amount), 0) AS month
                FROM sales_returns WHERE organization_id = :orgId AND store_id IN (:stores)
                  AND return_date BETWEEN :monthStart AND :today""", p);
        BigDecimal margin = null;
        BigDecimal marginPct = null;
        if (cost) {
            BigDecimal monthCost = jdbc.queryForObject("""
                    SELECT coalesce(sum(round(l.quantity * l.cost_price, 2)), 0)
                    FROM sales_invoice_lines l JOIN sales_invoices i ON i.id = l.invoice_id
                    WHERE i.organization_id = :orgId AND i.store_id IN (:stores)
                      AND i.invoice_date BETWEEN :monthStart AND :today""", p, BigDecimal.class);
            BigDecimal taxable = (BigDecimal) totals.get("month_taxable");
            margin = taxable.subtract(monthCost);
            marginPct = taxable.signum() == 0 ? null : margin.multiply(BigDecimal.valueOf(100))
                    .divide(taxable, 2, RoundingMode.HALF_UP);
        }
        List<TrendPoint> trend = jdbc.query("""
                SELECT d::date AS day, coalesce(sum(i.net_amount), 0) AS net
                FROM generate_series(CAST(:trendStart AS date), CAST(:today AS date), interval '1 day') d
                LEFT JOIN sales_invoices i ON i.invoice_date = d::date AND i.organization_id = :orgId
                     AND i.store_id IN (:stores)
                GROUP BY d ORDER BY d""", p,
                (rs, i) -> new TrendPoint(rs.getObject("day", LocalDate.class), rs.getBigDecimal("net")));
        List<Amount> modes = jdbc.query("""
                SELECT sp.mode, sum(sp.amount) AS amount, count(DISTINCT i.id) AS bills
                FROM sales_invoice_payments sp JOIN sales_invoices i ON i.id = sp.invoice_id
                WHERE i.organization_id = :orgId AND i.store_id IN (:stores) AND i.invoice_date BETWEEN :monthStart AND :today
                GROUP BY sp.mode ORDER BY amount DESC""", p,
                (rs, i) -> new Amount(rs.getString("mode"), rs.getBigDecimal("amount"), rs.getLong("bills")));
        List<Amount> top = jdbc.query("""
                SELECT pr.name || coalesce(' ' || pr.strength, '') AS name, sum(l.line_total) AS amount,
                       sum(l.quantity) AS qty
                FROM sales_invoice_lines l JOIN sales_invoices i ON i.id = l.invoice_id JOIN products pr ON pr.id = l.product_id
                WHERE i.organization_id = :orgId AND i.store_id IN (:stores) AND i.invoice_date BETWEEN :monthStart AND :today
                GROUP BY pr.name, pr.strength ORDER BY amount DESC LIMIT 10""", p,
                (rs, i) -> new Amount(rs.getString("name"), rs.getBigDecimal("amount"), rs.getBigDecimal("qty").longValue()));
        long monthBills = ((Number) totals.get("month_bills")).longValue();
        BigDecimal monthNet = (BigDecimal) totals.get("month_net");
        return new Sales((BigDecimal) totals.get("today_net"), ((Number) totals.get("today_bills")).longValue(),
                (BigDecimal) returns.get("today"), monthNet, monthBills,
                monthBills == 0 ? BigDecimal.ZERO : monthNet.divide(BigDecimal.valueOf(monthBills), 2, RoundingMode.HALF_UP),
                (BigDecimal) returns.get("month"), margin, marginPct, (BigDecimal) totals.get("last30"),
                (BigDecimal) totals.get("prev30"), trend, modes, top);
    }

    private Stock stock(Snapshot s, UUID org, Set<UUID> stores, LocalDate today, boolean cost) {
        UUID single = stores.size() == 1 ? stores.iterator().next() : null;
        int alertDays = access.configInt(s.header(), single, "inventory.expiry_alert_days");
        int deadDays = access.configInt(s.header(), single, "reports.dead_stock_days");
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("orgId", org).addValue("stores", stores)
                .addValue("today", today).addValue("alertUntil", today.plusDays(alertDays))
                .addValue("deadSince", today.minusDays(deadDays));
        Map<String, Object> b = jdbc.queryForMap("""
                SELECT coalesce(sum(round(quantity_available * cost_price, 2)), 0) AS value,
                       count(*) FILTER (WHERE expiry_date >= :today AND expiry_date <= :alertUntil) AS near,
                       coalesce(sum(round(quantity_available * mrp, 2))
                           FILTER (WHERE expiry_date >= :today AND expiry_date <= :alertUntil), 0) AS near_value,
                       count(*) FILTER (WHERE expiry_date < :today) AS expired,
                       coalesce(sum(round(quantity_available * mrp, 2)) FILTER (WHERE expiry_date < :today), 0) AS expired_value
                FROM stock_batches WHERE organization_id = :orgId AND store_id IN (:stores) AND quantity_available > 0""", p);
        Long low = jdbc.queryForObject("""
                SELECT count(*) FROM store_product_settings sps
                JOIN products pr ON pr.id = sps.product_id AND pr.status = 'ACTIVE'
                LEFT JOIN LATERAL (SELECT coalesce(sum(b.quantity_available), 0) AS q FROM stock_batches b
                                   WHERE b.store_id = sps.store_id AND b.product_id = sps.product_id
                                     AND b.expiry_date >= :today) x ON TRUE
                WHERE sps.organization_id = :orgId AND sps.store_id IN (:stores) AND sps.is_active
                  AND ((sps.min_stock IS NOT NULL AND x.q < sps.min_stock)
                       OR (sps.reorder_level IS NOT NULL AND x.q <= sps.reorder_level))""", p, Long.class);
        Long dead = jdbc.queryForObject("""
                SELECT count(*) FROM stock_balances sb
                WHERE sb.organization_id = :orgId AND sb.store_id IN (:stores) AND sb.quantity > 0
                  AND NOT EXISTS (SELECT 1 FROM sales_invoice_lines l JOIN sales_invoices i ON i.id = l.invoice_id
                                  WHERE i.store_id = sb.store_id AND l.product_id = sb.product_id
                                    AND i.invoice_date >= :deadSince)
                  AND NOT EXISTS (SELECT 1 FROM stock_batches b WHERE b.store_id = sb.store_id
                                  AND b.product_id = sb.product_id AND b.created_at >= CAST(:deadSince AS date))""",
                p, Long.class);
        return new Stock(cost ? (BigDecimal) b.get("value") : null, ((Number) b.get("near")).longValue(),
                (BigDecimal) b.get("near_value"), ((Number) b.get("expired")).longValue(),
                (BigDecimal) b.get("expired_value"), low == null ? 0 : low, dead == null ? 0 : dead, alertDays, deadDays);
    }

    private Dues receivables(UUID org, Set<UUID> stores, LocalDate today) {
        Map<String, Object> r = jdbc.queryForMap("""
                SELECT coalesce(sum(o), 0) AS outstanding,
                       coalesce(sum(o) FILTER (WHERE due < :today), 0) AS overdue,
                       coalesce(sum(o) FILTER (WHERE due >= :today AND due <= :week), 0) AS week,
                       count(DISTINCT customer_id) AS parties
                FROM (SELECT i.customer_id, i.credit_amount - i.received_amount - i.credited_amount AS o,
                             i.invoice_date + c.credit_days AS due
                      FROM sales_invoices i JOIN customers c ON c.id = i.customer_id
                      WHERE i.organization_id = :orgId AND i.store_id IN (:stores)
                        AND i.credit_amount - i.received_amount - i.credited_amount > 0) t""",
                new MapSqlParameterSource().addValue("orgId", org).addValue("stores", stores).addValue("today", today)
                        .addValue("week", today.plusDays(7)));
        return dues(r);
    }

    private Dues payables(UUID org, Set<UUID> stores, LocalDate today) {
        Map<String, Object> r = jdbc.queryForMap("""
                SELECT coalesce(sum(o), 0) AS outstanding,
                       coalesce(sum(o) FILTER (WHERE due_date < :today), 0) AS overdue,
                       coalesce(sum(o) FILTER (WHERE due_date >= :today AND due_date <= :week), 0) AS week,
                       count(DISTINCT supplier_id) AS parties
                FROM (SELECT supplier_id, due_date, net_amount - paid_amount - returned_amount AS o
                      FROM purchase_invoices WHERE organization_id = :orgId AND store_id IN (:stores) AND status = 'POSTED'
                        AND net_amount - paid_amount - returned_amount > 0) t""",
                new MapSqlParameterSource().addValue("orgId", org).addValue("stores", stores).addValue("today", today)
                        .addValue("week", today.plusDays(7)));
        return dues(r);
    }

    private static Dues dues(Map<String, Object> r) {
        return new Dues((BigDecimal) r.get("outstanding"), (BigDecimal) r.get("overdue"), (BigDecimal) r.get("week"),
                ((Number) r.get("parties")).longValue());
    }

    private Pending pending(Snapshot s, UUID org, Set<UUID> all, UUID storeId, Set<UUID> stockStores) {
        Set<UUID> stockApprovers = narrowed(s.storesWith("INVENTORY_APPROVE"), storeId);
        Set<UUID> purchaseApprovers = narrowed(s.storesWith("PURCHASE_APPROVE"), storeId);
        Map<String, Object> params = new HashMap<>();
        params.put("orgId", org);
        params.put("user", s.header().userId());
        params.put("all", all);
        long stock = stockApprovers.isEmpty() ? 0 : count("""
                SELECT count(*) FROM inventory_documents WHERE organization_id = :orgId AND store_id IN (:s)
                  AND status = 'PENDING_APPROVAL'""", params, stockApprovers);
        long purchase = purchaseApprovers.isEmpty() ? 0 : count("""
                SELECT count(*) FROM purchase_invoices WHERE organization_id = :orgId AND store_id IN (:s)
                  AND status = 'PENDING_APPROVAL'""", params, purchaseApprovers);
        long drafts = count("""
                SELECT (SELECT count(*) FROM inventory_documents WHERE organization_id = :orgId AND store_id IN (:s)
                          AND status = 'DRAFT' AND created_by = :user)
                     + (SELECT count(*) FROM purchase_invoices WHERE organization_id = :orgId AND store_id IN (:s)
                          AND status = 'DRAFT' AND created_by = :user)
                     + (SELECT count(*) FROM purchase_orders WHERE organization_id = :orgId AND store_id IN (:s)
                          AND status = 'DRAFT' AND created_by = :user)""", params, all);
        long reorder = stockStores.isEmpty() ? 0 : count("""
                SELECT count(*) FROM store_product_settings sps
                JOIN products pr ON pr.id = sps.product_id AND pr.status = 'ACTIVE'
                LEFT JOIN LATERAL (SELECT coalesce(sum(b.quantity_available), 0) AS q FROM stock_batches b
                                   WHERE b.store_id = sps.store_id AND b.product_id = sps.product_id
                                     AND b.expiry_date >= CURRENT_DATE) x ON TRUE
                WHERE sps.organization_id = :orgId AND sps.store_id IN (:s) AND sps.is_active
                  AND sps.reorder_level IS NOT NULL AND x.q <= sps.reorder_level""", params, stockStores);
        return new Pending(stock, purchase, drafts, reorder);
    }

    private long count(String sql, Map<String, Object> params, Set<UUID> stores) {
        Map<String, Object> p = new HashMap<>(params);
        p.put("s", stores);
        Long n = jdbc.queryForObject(sql, p, Long.class);
        return n == null ? 0 : n;
    }

    private List<StoreRow> storeRows(UUID org, Set<UUID> all, Set<UUID> salesStores, Set<UUID> valueStores,
                                     LocalDate today) {
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("orgId", org).addValue("all", all)
                .addValue("today", today).addValue("monthStart", today.withDayOfMonth(1));
        List<StoreRow> rows = new ArrayList<>();
        jdbc.query("""
                SELECT s.id, s.name,
                       (SELECT coalesce(sum(net_amount), 0) FROM sales_invoices i WHERE i.store_id = s.id
                          AND i.invoice_date = :today) AS today_net,
                       (SELECT coalesce(sum(net_amount), 0) FROM sales_invoices i WHERE i.store_id = s.id
                          AND i.invoice_date BETWEEN :monthStart AND :today) AS month_net,
                       (SELECT coalesce(sum(round(b.quantity_available * b.cost_price, 2)), 0) FROM stock_batches b
                          WHERE b.store_id = s.id AND b.quantity_available > 0) AS stock_value
                FROM stores s WHERE s.organization_id = :orgId AND s.id IN (:all) ORDER BY s.name""", p, rs -> {
            UUID id = rs.getObject("id", UUID.class);
            boolean sales = salesStores.contains(id);
            rows.add(new StoreRow(id, rs.getString("name"), sales ? rs.getBigDecimal("today_net") : null,
                    sales ? rs.getBigDecimal("month_net") : null,
                    valueStores.contains(id) ? rs.getBigDecimal("stock_value") : null));
        });
        return rows;
    }
}
