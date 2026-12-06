package com.finsure.pharmacy.reports;

import com.finsure.reporting.ReportModel.Area;
import com.finsure.reporting.ReportModel.Column;
import com.finsure.reporting.ReportModel.ColumnType;
import com.finsure.reporting.ReportModel.Option;
import com.finsure.reporting.ReportModel.ParameterType;
import com.finsure.reporting.ReportModel.Params;
import com.finsure.reporting.ReportModel.Parameter;
import com.finsure.reporting.ReportModel.Query;
import com.finsure.reporting.ReportModel.Scope;
import com.finsure.reporting.SqlFilter;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stock and expiry reports. A batch is expired when its expiry date is before today; stock
 * values are at batch cost (FIFO) and shown only to users who may see costs.
 */
final class StockReports {

    private StockReports() {
    }

    static final String VIEW = "INVENTORY_VIEW";
    static final String COST = "INVENTORY_VALUATION_VIEW";

    @Component
    static class Summary extends BaseReport {

        Summary() {
            super("STOCK_SUMMARY", "Stock summary", "Quantity in stock per product and store, saleable and expired",
                    Area.STOCK, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.store(), Parameter.select("zero", "Products", "NO",
                    new Option("NO", "In stock only"), new Option("YES", "Include out of stock")));
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return cols(canSeeCost, List.of(Column.text("store", "Store"), Column.text("code", "Code"),
                    Column.text("product", "Product"), Column.text("unit", "Unit"), Column.qty("quantity", "In stock"),
                    Column.qty("saleable", "Saleable"), Column.qty("expired", "Expired"),
                    Column.number("batches", "Batches", false)),
                    List.of(Column.money("value", "Value (batch cost)")));
        }

        @Override
        public Query query(Scope scope, Params params) {
            boolean zero = "YES".equals(params.choice("zero", "NO", Set.of("YES", "NO")));
            Map<String, Object> p = scopeParams(scope);
            String sql = """
                    SELECT s.name AS store, pr.code, pr.name || coalesce(' ' || pr.strength, '') AS product, pu.code AS unit,
                           sb.quantity, coalesce(x.saleable, 0) AS saleable, coalesce(x.expired, 0) AS expired,
                           coalesce(x.batches, 0) AS batches, coalesce(x.value, 0) AS value
                    FROM stock_balances sb JOIN stores s ON s.id = sb.store_id JOIN products pr ON pr.id = sb.product_id
                    JOIN units pu ON pu.id = pr.pack_unit_id
                    LEFT JOIN LATERAL (
                        SELECT sum(b.quantity_available) FILTER (WHERE b.expiry_date >= :today) AS saleable,
                               sum(b.quantity_available) FILTER (WHERE b.expiry_date < :today) AS expired,
                               count(*) FILTER (WHERE b.quantity_available > 0) AS batches,
                               sum(round(b.quantity_available * b.cost_price, 2)) AS value
                        FROM stock_batches b WHERE b.store_id = sb.store_id AND b.product_id = sb.product_id) x ON TRUE
                    WHERE sb.organization_id = :orgId AND sb.store_id IN (:stores)"""
                    + (zero ? "" : " AND sb.quantity > 0");
            return new Query(sql, p, "product, store");
        }
    }

    @Component
    static class Batches extends BaseReport {

        Batches() {
            super("BATCH_STOCK", "Batch-wise stock", "Every batch in stock with expiry, MRP and supplier", Area.STOCK, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.store(), Parameter.of("productId", "Product", ParameterType.PRODUCT),
                    Parameter.of("supplierId", "Supplier", ParameterType.SUPPLIER));
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return cols(canSeeCost, List.of(Column.text("store", "Store"), Column.text("product", "Product"),
                    Column.text("batch_no", "Batch"), Column.date("expiry_date", "Expiry"),
                    Column.text("supplier", "Supplier"),
                    new Column("mrp", "MRP", ColumnType.MONEY, false), Column.qty("quantity", "In stock"),
                    Column.money("mrp_value", "MRP value")),
                    List.of(new Column("cost_price", "Cost / pack", ColumnType.MONEY, false),
                            Column.money("value", "Value (cost)")));
        }

        @Override
        public Query query(Scope scope, Params params) {
            SqlFilter f = new SqlFilter()
                    .always("b.organization_id = :orgId").always("b.store_id IN (:stores)")
                    .always("b.quantity_available > 0")
                    .when(params.uuid("productId"), "b.product_id = :productId", "productId")
                    .when(params.uuid("supplierId"), "b.supplier_id = :supplierId", "supplierId");
            Map<String, Object> p = scopeParams(scope);
            p.putAll(f.params());
            String sql = """
                    SELECT s.name AS store, pr.name || coalesce(' ' || pr.strength, '') AS product, b.batch_no,
                           b.expiry_date, su.name AS supplier, b.mrp, b.quantity_available AS quantity,
                           round(b.quantity_available * b.mrp, 2) AS mrp_value, b.cost_price,
                           round(b.quantity_available * b.cost_price, 2) AS value
                    FROM stock_batches b JOIN stores s ON s.id = b.store_id JOIN products pr ON pr.id = b.product_id
                    LEFT JOIN suppliers su ON su.id = b.supplier_id""" + f.where();
            return new Query(sql, p, "product, expiry_date, batch_no");
        }
    }

    /** Opening + movements = closing for a period, per product and store, from the stock ledger. */
    @Component
    static class Movement extends BaseReport {

        Movement() {
            super("STOCK_MOVEMENT", "Stock movement summary",
                    "Opening, purchases, sales, returns, transfers, adjustments and closing per product", Area.STOCK, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.dateRange(), Parameter.store(),
                    Parameter.of("productId", "Product", ParameterType.PRODUCT));
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return List.of(Column.text("store", "Store"), Column.text("product", "Product"),
                    Column.qty("opening", "Opening"), Column.qty("purchases", "Purchased"),
                    Column.qty("purchase_returns", "Returned to supplier"), Column.qty("sales", "Sold"),
                    Column.qty("sales_returns", "Customer returns"), Column.qty("transfers_in", "Transfers in"),
                    Column.qty("transfers_out", "Transfers out"), Column.qty("adjustments", "Opening stock / adjustments"),
                    Column.qty("write_offs", "Written off"), Column.qty("closing", "Closing"));
        }

        @Override
        public Query query(Scope scope, Params params) {
            SqlFilter f = new SqlFilter()
                    .always("m.organization_id = :orgId").always("m.store_id IN (:stores)")
                    .always("(m.occurred_at AT TIME ZONE '" + ZONE + "')::date <= :to")
                    .when(params.uuid("productId"), "m.product_id = :productId", "productId");
            Map<String, Object> p = scopeParams(scope);
            p.putAll(f.params());
            p.put("from", params.from());
            p.put("to", params.to());
            String in = "(m.occurred_at AT TIME ZONE '" + ZONE + "')::date >= :from";
            String sql = """
                    SELECT s.name AS store, pr.name || coalesce(' ' || pr.strength, '') AS product,
                           sum(m.quantity) FILTER (WHERE NOT (%1$s)) AS opening,
                           coalesce(sum(m.quantity) FILTER (WHERE %1$s AND m.movement_type = 'PURCHASE'), 0) AS purchases,
                           coalesce(-sum(m.quantity) FILTER (WHERE %1$s AND m.movement_type = 'PURCHASE_RETURN'), 0) AS purchase_returns,
                           coalesce(-sum(m.quantity) FILTER (WHERE %1$s AND m.movement_type = 'SALE'), 0) AS sales,
                           coalesce(sum(m.quantity) FILTER (WHERE %1$s AND m.movement_type = 'SALE_RETURN'), 0) AS sales_returns,
                           coalesce(sum(m.quantity) FILTER (WHERE %1$s AND m.movement_type = 'TRANSFER_IN'), 0) AS transfers_in,
                           coalesce(-sum(m.quantity) FILTER (WHERE %1$s AND m.movement_type = 'TRANSFER_OUT'), 0) AS transfers_out,
                           coalesce(sum(m.quantity) FILTER (WHERE %1$s AND m.movement_type IN ('OPENING', 'ADJUSTMENT_IN',
                               'ADJUSTMENT_OUT', 'COUNT_GAIN', 'COUNT_LOSS')), 0) AS adjustments,
                           coalesce(-sum(m.quantity) FILTER (WHERE %1$s AND m.movement_type IN ('DAMAGE_WRITE_OFF',
                               'EXPIRY_WRITE_OFF')), 0) AS write_offs,
                           sum(m.quantity) AS closing
                    FROM stock_movements m JOIN stores s ON s.id = m.store_id JOIN products pr ON pr.id = m.product_id
                    %2$s
                    GROUP BY s.name, pr.name, pr.strength""".formatted(in, f.where());
            String wrapped = "SELECT store, product, coalesce(opening, 0) AS opening, purchases, purchase_returns, sales, "
                    + "sales_returns, transfers_in, transfers_out, adjustments, write_offs, closing FROM (" + sql + ") t";
            return new Query(wrapped, p, "product, store");
        }
    }

    /** Fast movers (most sold) or slow movers (in stock, least sold) in a period. */
    @Component
    static class Movers extends BaseReport {

        Movers() {
            super("STOCK_MOVERS", "Fast and slow movers", "Products ranked by quantity sold in the period", Area.STOCK, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.dateRange(), Parameter.store(),
                    Parameter.select("kind", "Show", "FAST", new Option("FAST", "Fast movers"),
                            new Option("SLOW", "Slow movers (in stock)")));
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return List.of(Column.text("store", "Store"), Column.text("product", "Product"),
                    Column.qty("sold", "Sold"), Column.money("sales_value", "Sales value"),
                    Column.qty("in_stock", "In stock"), Column.date("last_sale", "Last sale"));
        }

        @Override
        public Query query(Scope scope, Params params) {
            boolean slow = "SLOW".equals(params.choice("kind", "FAST", Set.of("FAST", "SLOW")));
            Map<String, Object> p = scopeParams(scope);
            p.put("from", params.from());
            p.put("to", params.to());
            String sql = """
                    SELECT s.name AS store, pr.name || coalesce(' ' || pr.strength, '') AS product,
                           coalesce(x.sold, 0) AS sold, coalesce(x.sales_value, 0) AS sales_value, sb.quantity AS in_stock,
                           (SELECT max(i2.invoice_date) FROM sales_invoice_lines l2 JOIN sales_invoices i2 ON i2.id = l2.invoice_id
                            WHERE i2.store_id = sb.store_id AND l2.product_id = sb.product_id) AS last_sale
                    FROM stock_balances sb JOIN stores s ON s.id = sb.store_id JOIN products pr ON pr.id = sb.product_id
                    LEFT JOIN LATERAL (
                        SELECT sum(l.quantity) AS sold, sum(l.line_total) AS sales_value
                        FROM sales_invoice_lines l JOIN sales_invoices i ON i.id = l.invoice_id
                        WHERE i.store_id = sb.store_id AND l.product_id = sb.product_id
                          AND i.invoice_date BETWEEN :from AND :to) x ON TRUE
                    WHERE sb.organization_id = :orgId AND sb.store_id IN (:stores)"""
                    + (slow ? " AND sb.quantity > 0" : " AND coalesce(x.sold, 0) > 0");
            return new Query(sql, p, slow ? "sold, product" : "sold DESC, product");
        }
    }

    /** In stock but not sold for N days (default reports.dead_stock_days). */
    @Component
    static class DeadStock extends BaseReport {

        DeadStock() {
            super("DEAD_STOCK", "Dead stock", "Products in stock with no sale for a number of days", Area.STOCK, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.store(), Parameter.number("days", "No sale for (days)", "90"));
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return cols(canSeeCost, List.of(Column.text("store", "Store"), Column.text("product", "Product"),
                    Column.qty("quantity", "In stock"), Column.date("last_sale", "Last sale"),
                    Column.date("last_received", "Last received")), List.of(Column.money("value", "Value (cost)")));
        }

        @Override
        public Query query(Scope scope, Params params) {
            int days = Math.max(1, Math.min(3650, params.integer("days", 90)));
            Map<String, Object> p = scopeParams(scope);
            p.put("since", scope.today().minusDays(days));
            String sql = """
                    SELECT * FROM (
                        SELECT s.name AS store, pr.name || coalesce(' ' || pr.strength, '') AS product, sb.quantity,
                               (SELECT max(i.invoice_date) FROM sales_invoice_lines l JOIN sales_invoices i ON i.id = l.invoice_id
                                WHERE i.store_id = sb.store_id AND l.product_id = sb.product_id) AS last_sale,
                               (SELECT max((b.created_at AT TIME ZONE '%s')::date) FROM stock_batches b
                                WHERE b.store_id = sb.store_id AND b.product_id = sb.product_id) AS last_received,
                               (SELECT sum(round(b.quantity_available * b.cost_price, 2)) FROM stock_batches b
                                WHERE b.store_id = sb.store_id AND b.product_id = sb.product_id) AS value
                        FROM stock_balances sb JOIN stores s ON s.id = sb.store_id JOIN products pr ON pr.id = sb.product_id
                        WHERE sb.organization_id = :orgId AND sb.store_id IN (:stores) AND sb.quantity > 0) t
                    WHERE (t.last_sale IS NULL OR t.last_sale < :since) AND (t.last_received IS NULL OR t.last_received < :since)
                    """.formatted(ZONE);
            return new Query(sql, p, "value DESC NULLS LAST, product");
        }
    }

    /** Stock value by batch cost (FIFO) and weighted average cost (needs the cost permission). */
    @Component
    static class Valuation extends BaseReport {

        Valuation() {
            super("STOCK_VALUATION", "Stock valuation", "Value at batch cost (FIFO) and weighted average cost",
                    Area.STOCK, COST);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.store());
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return List.of(Column.text("store", "Store"), Column.text("product", "Product"),
                    Column.qty("quantity", "Quantity"), new Column("avg_cost", "Avg cost", ColumnType.MONEY, false),
                    Column.money("fifo_value", "FIFO value"), Column.money("wavg_value", "Weighted avg value"),
                    Column.money("expired_value", "Expired value"));
        }

        @Override
        public Query query(Scope scope, Params params) {
            Map<String, Object> p = scopeParams(scope);
            String sql = """
                    SELECT s.name AS store, pr.name || coalesce(' ' || pr.strength, '') AS product, sb.quantity,
                           sb.avg_cost, coalesce(x.fifo, 0) AS fifo_value, round(sb.quantity * sb.avg_cost, 2) AS wavg_value,
                           coalesce(x.expired, 0) AS expired_value
                    FROM stock_balances sb JOIN stores s ON s.id = sb.store_id JOIN products pr ON pr.id = sb.product_id
                    LEFT JOIN LATERAL (
                        SELECT sum(round(b.quantity_available * b.cost_price, 2)) AS fifo,
                               sum(round(b.quantity_available * b.cost_price, 2)) FILTER (WHERE b.expiry_date < :today) AS expired
                        FROM stock_batches b WHERE b.store_id = sb.store_id AND b.product_id = sb.product_id) x ON TRUE
                    WHERE sb.organization_id = :orgId AND sb.store_id IN (:stores) AND sb.quantity <> 0""";
            return new Query(sql, p, "product, store");
        }
    }

    static final Option[] BUCKETS = {new Option("EXPIRED", "Expired"), new Option("D30", "Within 30 days"),
            new Option("D60", "Within 60 days"), new Option("D90", "Within 90 days"),
            new Option("D180", "Within 180 days")};

    static String bucketCondition(String bucket, Map<String, Object> p, Scope scope) {
        if ("EXPIRED".equals(bucket)) {
            return "b.expiry_date < :today";
        }
        int days = Integer.parseInt(bucket.substring(1));
        p.put("until", scope.today().plusDays(days));
        return "b.expiry_date >= :today AND b.expiry_date <= :until";
    }

    @Component
    static class Expiry extends BaseReport {

        Expiry() {
            super("EXPIRY", "Expiry report", "Expired batches, or batches expiring within 30, 60, 90 or 180 days",
                    Area.EXPIRY, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.store(), Parameter.select("bucket", "Expiry", "D90", BUCKETS),
                    Parameter.of("supplierId", "Supplier", ParameterType.SUPPLIER));
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return cols(canSeeCost, List.of(Column.text("store", "Store"), Column.text("product", "Product"),
                    Column.text("batch_no", "Batch"), Column.date("expiry_date", "Expiry"),
                    Column.number("days_left", "Days left", false), Column.text("supplier", "Supplier"),
                    Column.qty("quantity", "Quantity"), Column.money("mrp_value", "MRP value")),
                    List.of(Column.money("value", "Value (cost)")));
        }

        @Override
        public Query query(Scope scope, Params params) {
            String bucket = params.choice("bucket", "D90", Set.of("EXPIRED", "D30", "D60", "D90", "D180"));
            Map<String, Object> p = scopeParams(scope);
            SqlFilter f = new SqlFilter()
                    .always("b.organization_id = :orgId").always("b.store_id IN (:stores)")
                    .always("b.quantity_available > 0").always(bucketCondition(bucket, p, scope))
                    .when(params.uuid("supplierId"), "b.supplier_id = :supplierId", "supplierId");
            p.putAll(f.params());
            String sql = """
                    SELECT s.name AS store, pr.name || coalesce(' ' || pr.strength, '') AS product, b.batch_no,
                           b.expiry_date, (b.expiry_date - CAST(:today AS date)) AS days_left, su.name AS supplier,
                           b.quantity_available AS quantity, round(b.quantity_available * b.mrp, 2) AS mrp_value,
                           round(b.quantity_available * b.cost_price, 2) AS value
                    FROM stock_batches b JOIN stores s ON s.id = b.store_id JOIN products pr ON pr.id = b.product_id
                    LEFT JOIN suppliers su ON su.id = b.supplier_id""" + f.where();
            return new Query(sql, p, "expiry_date, product, batch_no");
        }
    }

    /** Expiring or expired stock grouped by supplier: what to claim back from whom. */
    @Component
    static class SupplierExpiry extends BaseReport {

        SupplierExpiry() {
            super("SUPPLIER_EXPIRY", "Supplier-wise expiry", "Expired or expiring stock grouped by supplier",
                    Area.EXPIRY, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.store(), Parameter.select("bucket", "Expiry", "EXPIRED", BUCKETS));
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return cols(canSeeCost, List.of(Column.text("supplier", "Supplier"), Column.number("batches", "Batches", true),
                    Column.number("products", "Products", false), Column.qty("quantity", "Quantity"),
                    Column.money("mrp_value", "MRP value")), List.of(Column.money("value", "Value (cost)")));
        }

        @Override
        public Query query(Scope scope, Params params) {
            String bucket = params.choice("bucket", "EXPIRED", Set.of("EXPIRED", "D30", "D60", "D90", "D180"));
            Map<String, Object> p = scopeParams(scope);
            String cond = bucketCondition(bucket, p, scope);
            String sql = """
                    SELECT coalesce(su.name, 'No supplier (opening stock)') AS supplier, count(*) AS batches,
                           count(DISTINCT b.product_id) AS products, sum(b.quantity_available) AS quantity,
                           sum(round(b.quantity_available * b.mrp, 2)) AS mrp_value,
                           sum(round(b.quantity_available * b.cost_price, 2)) AS value
                    FROM stock_batches b LEFT JOIN suppliers su ON su.id = b.supplier_id
                    WHERE b.organization_id = :orgId AND b.store_id IN (:stores) AND b.quantity_available > 0 AND %s
                    GROUP BY 1""".formatted(cond);
            return new Query(sql, p, "value DESC, supplier");
        }
    }
}
