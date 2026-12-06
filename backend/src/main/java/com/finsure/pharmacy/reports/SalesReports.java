package com.finsure.pharmacy.reports;

import com.finsure.reporting.ReportModel.Area;
import com.finsure.reporting.ReportModel.Column;
import com.finsure.reporting.ReportModel.Option;
import com.finsure.reporting.ReportModel.Params;
import com.finsure.reporting.ReportModel.Parameter;
import com.finsure.reporting.ReportModel.Query;
import com.finsure.reporting.ReportModel.Scope;
import com.finsure.reporting.SqlFilter;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Sales reports: daily summary, analysis by dimension, GST register, returns and HSN summary. */
final class SalesReports {

    private SalesReports() {
    }

    static final String VIEW = "SALES_VIEW";

    /** Sales and returns per day or month, with margin (taxable value − batch cost) for cost viewers. */
    @Component
    static class DailySummary extends BaseReport {

        DailySummary() {
            super("SALES_SUMMARY", "Sales summary", "Bills, GST, returns and net sales per day or month",
                    Area.SALES, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.dateRange(), Parameter.store(),
                    Parameter.select("unit", "Show by", "DAY", PERIOD_UNITS));
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return cols(canSeeCost, List.of(Column.date("period", "Date"), Column.number("bills", "Bills", true),
                    Column.money("gross", "Gross"), Column.money("discount", "Discount"),
                    Column.money("taxable", "Taxable"), Column.money("cgst", "CGST"), Column.money("sgst", "SGST"),
                    Column.money("igst", "IGST"), Column.money("net", "Net sales"), Column.money("returns", "Returns"),
                    Column.money("net_after_returns", "After returns")),
                    List.of(Column.money("cost", "Cost"), Column.money("margin", "Margin"),
                            Column.percent("margin_pct", "Margin %")));
        }

        @Override
        public Query query(Scope scope, Params params) {
            Map<String, Object> p = scopeParams(scope);
            p.put("from", params.from());
            p.put("to", params.to());
            p.put("unit", "MONTH".equals(params.choice("unit", "DAY", Set.of("DAY", "MONTH"))) ? "month" : "day");
            String sql = """
                    WITH s AS (
                        SELECT date_trunc(CAST(:unit AS text), i.invoice_date::timestamp)::date AS period, count(*) AS bills,
                               sum(i.gross_amount) AS gross, sum(i.discount_amount) AS discount,
                               sum(i.taxable_amount) AS taxable, sum(i.cgst_amount) AS cgst, sum(i.sgst_amount) AS sgst,
                               sum(i.igst_amount) AS igst, sum(i.net_amount) AS net
                        FROM sales_invoices i
                        WHERE i.organization_id = :orgId AND i.store_id IN (:stores)
                          AND i.invoice_date BETWEEN :from AND :to
                        GROUP BY 1),
                    c AS (
                        SELECT date_trunc(CAST(:unit AS text), i.invoice_date::timestamp)::date AS period,
                               sum(round(l.quantity * l.cost_price, 2)) AS cost
                        FROM sales_invoice_lines l JOIN sales_invoices i ON i.id = l.invoice_id
                        WHERE i.organization_id = :orgId AND i.store_id IN (:stores)
                          AND i.invoice_date BETWEEN :from AND :to
                        GROUP BY 1),
                    r AS (
                        SELECT date_trunc(CAST(:unit AS text), r.return_date::timestamp)::date AS period,
                               sum(r.net_amount) AS returns
                        FROM sales_returns r
                        WHERE r.organization_id = :orgId AND r.store_id IN (:stores)
                          AND r.return_date BETWEEN :from AND :to
                        GROUP BY 1)
                    SELECT d.period, coalesce(s.bills, 0) AS bills, coalesce(s.gross, 0) AS gross,
                           coalesce(s.discount, 0) AS discount, coalesce(s.taxable, 0) AS taxable,
                           coalesce(s.cgst, 0) AS cgst, coalesce(s.sgst, 0) AS sgst, coalesce(s.igst, 0) AS igst,
                           coalesce(s.net, 0) AS net, coalesce(r.returns, 0) AS returns,
                           coalesce(s.net, 0) - coalesce(r.returns, 0) AS net_after_returns,
                           coalesce(c.cost, 0) AS cost, coalesce(s.taxable, 0) - coalesce(c.cost, 0) AS margin,
                           CASE WHEN coalesce(s.taxable, 0) = 0 THEN NULL
                                ELSE round((s.taxable - coalesce(c.cost, 0)) * 100 / s.taxable, 2) END AS margin_pct
                    FROM (SELECT period FROM s UNION SELECT period FROM r) d
                    LEFT JOIN s ON s.period = d.period LEFT JOIN r ON r.period = d.period
                    LEFT JOIN c ON c.period = d.period""";
            return new Query(sql, p, "period");
        }
    }

    /** Sales grouped by product, category, manufacturer, customer, cashier or payment mode. */
    @Component
    static class Analysis extends BaseReport {

        static final Set<String> GROUPS = Set.of("PRODUCT", "CATEGORY", "MANUFACTURER", "CUSTOMER", "CASHIER", "PAYMENT_MODE");

        Analysis() {
            super("SALES_ANALYSIS", "Sales analysis",
                    "Sales by product, category, manufacturer, customer, cashier or payment mode", Area.SALES, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.dateRange(), Parameter.store(),
                    Parameter.select("groupBy", "Group by", "PRODUCT", new Option("PRODUCT", "Product"),
                            new Option("CATEGORY", "Category"), new Option("MANUFACTURER", "Manufacturer"),
                            new Option("CUSTOMER", "Customer"), new Option("CASHIER", "Cashier"),
                            new Option("PAYMENT_MODE", "Payment mode")));
        }

        private static String group(Params params) {
            return params.choice("groupBy", "PRODUCT", GROUPS);
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            String g = group(params);
            return switch (g) {
                case "PRODUCT", "CATEGORY", "MANUFACTURER" -> cols(canSeeCost, List.of(
                        Column.text("name", switch (g) { case "PRODUCT" -> "Product"; case "CATEGORY" -> "Category";
                            default -> "Manufacturer"; }),
                        Column.qty("quantity", "Quantity"), Column.number("bills", "Bills", false),
                        Column.money("taxable", "Taxable"), Column.money("net", "Net sales"),
                        Column.qty("returned", "Returned qty")),
                        List.of(Column.money("cost", "Cost"), Column.money("margin", "Margin"),
                                Column.percent("margin_pct", "Margin %")));
                case "PAYMENT_MODE" -> List.of(Column.text("name", "Payment mode"),
                        Column.number("bills", "Bills", true), Column.money("amount", "Amount"));
                default -> List.of(Column.text("name", "CUSTOMER".equals(g) ? "Customer" : "Cashier"),
                        Column.number("bills", "Bills", true), Column.money("net", "Net sales"),
                        Column.money("returned_amount", "Returned"), Column.money("credit", "On credit"));
            };
        }

        @Override
        public Query query(Scope scope, Params params) {
            Map<String, Object> p = scopeParams(scope);
            p.put("from", params.from());
            p.put("to", params.to());
            String where = " i.organization_id = :orgId AND i.store_id IN (:stores) AND i.invoice_date BETWEEN :from AND :to";
            String g = group(params);
            String sql = switch (g) {
                case "PRODUCT", "CATEGORY", "MANUFACTURER" -> {
                    String name = switch (g) {
                        case "PRODUCT" -> "pr.name || coalesce(' ' || pr.strength, '')";
                        case "CATEGORY" -> "coalesce(cat.name, 'Uncategorised')";
                        default -> "coalesce(m.name, 'No manufacturer')";
                    };
                    yield """
                            SELECT %s AS name, sum(l.quantity) AS quantity, count(DISTINCT i.id) AS bills,
                                   sum(l.taxable_amount) AS taxable, sum(l.line_total) AS net,
                                   sum(l.returned_quantity) AS returned, sum(round(l.quantity * l.cost_price, 2)) AS cost,
                                   sum(l.taxable_amount) - sum(round(l.quantity * l.cost_price, 2)) AS margin,
                                   CASE WHEN sum(l.taxable_amount) = 0 THEN NULL ELSE round((sum(l.taxable_amount)
                                        - sum(round(l.quantity * l.cost_price, 2))) * 100 / sum(l.taxable_amount), 2) END
                                       AS margin_pct
                            FROM sales_invoice_lines l
                            JOIN sales_invoices i ON i.id = l.invoice_id
                            JOIN products pr ON pr.id = l.product_id
                            LEFT JOIN product_categories cat ON cat.id = pr.category_id
                            LEFT JOIN manufacturers m ON m.id = pr.manufacturer_id
                            WHERE %s
                            GROUP BY 1""".formatted(name, where);
                }
                case "PAYMENT_MODE" -> """
                        SELECT sp.mode AS name, count(DISTINCT i.id) AS bills, sum(sp.amount) AS amount
                        FROM sales_invoice_payments sp JOIN sales_invoices i ON i.id = sp.invoice_id
                        WHERE %s GROUP BY 1""".formatted(where);
                case "CASHIER" -> """
                        SELECT coalesce(up.full_name, 'Unknown') AS name, count(*) AS bills, sum(i.net_amount) AS net,
                               sum(i.returned_amount) AS returned_amount, sum(i.credit_amount) AS credit
                        FROM sales_invoices i LEFT JOIN user_profiles up ON up.user_id = i.created_by
                        WHERE %s GROUP BY 1""".formatted(where);
                default -> """
                        SELECT coalesce(c.name, i.customer_name, 'Walk-in') AS name, count(*) AS bills,
                               sum(i.net_amount) AS net, sum(i.returned_amount) AS returned_amount,
                               sum(i.credit_amount) AS credit
                        FROM sales_invoices i LEFT JOIN customers c ON c.id = i.customer_id
                        WHERE %s GROUP BY 1""".formatted(where);
            };
            String order = switch (g) {
                case "PAYMENT_MODE" -> "amount DESC";
                default -> "net DESC, name";
            };
            return new Query(sql, p, order);
        }
    }

    /** Bill-by-bill register with the GST split, for books and GST preparation (reference only). */
    @Component
    static class Register extends BaseReport {

        Register() {
            super("SALES_REGISTER", "Sales register (GST)", "Every bill with taxable value, CGST, SGST, IGST and tenders",
                    Area.SALES, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.dateRange(), Parameter.store(), Parameter.of("customerId", "Customer",
                    com.finsure.reporting.ReportModel.ParameterType.CUSTOMER));
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return List.of(Column.text("invoice_no", "Bill"), Column.date("invoice_date", "Date"),
                    Column.text("store", "Store"), Column.text("customer", "Customer"),
                    Column.text("gstin", "Customer GSTIN"), Column.text("place_of_supply", "Place of supply"),
                    Column.money("taxable", "Taxable"), Column.money("cgst", "CGST"), Column.money("sgst", "SGST"),
                    Column.money("igst", "IGST"), Column.money("cess", "Cess"), Column.money("round_off", "Round off"),
                    Column.money("net", "Total"), Column.text("tenders", "Paid by"));
        }

        @Override
        public Query query(Scope scope, Params params) {
            SqlFilter f = new SqlFilter()
                    .always("i.organization_id = :orgId").always("i.store_id IN (:stores)")
                    .always("i.invoice_date BETWEEN :from AND :to")
                    .when(params.uuid("customerId"), "i.customer_id = :customerId", "customerId");
            Map<String, Object> p = scopeParams(scope);
            p.putAll(f.params());
            p.put("from", params.from());
            p.put("to", params.to());
            String sql = """
                    SELECT i.invoice_no, i.invoice_date, s.name AS store,
                           coalesce(c.name, i.customer_name, 'Walk-in') AS customer, i.customer_gstin AS gstin,
                           i.place_of_supply, i.taxable_amount AS taxable, i.cgst_amount AS cgst, i.sgst_amount AS sgst,
                           i.igst_amount AS igst, i.cess_amount AS cess, i.round_off, i.net_amount AS net,
                           (SELECT string_agg(sp.mode || ' ' || sp.amount, ', ' ORDER BY sp.mode)
                            FROM sales_invoice_payments sp WHERE sp.invoice_id = i.id) AS tenders,
                           i.created_at
                    FROM sales_invoices i JOIN stores s ON s.id = i.store_id
                    LEFT JOIN customers c ON c.id = i.customer_id""" + f.where();
            return new Query(sql, p, "invoice_date, created_at, invoice_no");
        }
    }

    @Component
    static class Returns extends BaseReport {

        Returns() {
            super("SALES_RETURNS", "Sales returns (credit notes)", "Credit notes with refund mode and reason",
                    Area.SALES, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.dateRange(), Parameter.store());
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return List.of(Column.text("credit_note_no", "Credit note"), Column.date("return_date", "Date"),
                    Column.text("store", "Store"), Column.text("invoice_no", "Against bill"),
                    Column.text("customer", "Customer"), Column.text("refund_mode", "Refund"),
                    Column.text("reason", "Reason"), Column.money("taxable", "Taxable"), Column.money("gst", "GST"),
                    Column.money("net", "Amount"));
        }

        @Override
        public Query query(Scope scope, Params params) {
            Map<String, Object> p = scopeParams(scope);
            p.put("from", params.from());
            p.put("to", params.to());
            String sql = """
                    SELECT r.credit_note_no, r.return_date, s.name AS store, i.invoice_no,
                           coalesce(i.customer_name, 'Walk-in') AS customer, r.refund_mode, r.reason,
                           r.taxable_amount AS taxable, r.cgst_amount + r.sgst_amount + r.igst_amount + r.cess_amount AS gst,
                           r.net_amount AS net, r.created_at
                    FROM sales_returns r JOIN sales_invoices i ON i.id = r.invoice_id JOIN stores s ON s.id = r.store_id
                    WHERE r.organization_id = :orgId AND r.store_id IN (:stores) AND r.return_date BETWEEN :from AND :to""";
            return new Query(sql, p, "return_date, created_at");
        }
    }

    /** HSN-wise summary of sales lines (reference figures for GST preparation; not a filing). */
    @Component
    static class HsnSummary extends BaseReport {

        HsnSummary() {
            super("SALES_HSN", "HSN-wise sales summary", "Quantity, taxable value and tax per HSN and rate",
                    Area.SALES, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.dateRange(), Parameter.store());
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return List.of(Column.text("hsn_code", "HSN"), Column.percent("gst_rate", "GST rate"),
                    Column.qty("quantity", "Quantity"), Column.money("taxable", "Taxable"),
                    Column.money("cgst", "CGST"), Column.money("sgst", "SGST"), Column.money("igst", "IGST"),
                    Column.money("cess", "Cess"), Column.money("total", "Total"));
        }

        @Override
        public Query query(Scope scope, Params params) {
            Map<String, Object> p = scopeParams(scope);
            p.put("from", params.from());
            p.put("to", params.to());
            String sql = """
                    SELECT l.hsn_code, l.gst_rate, sum(l.quantity) AS quantity, sum(l.taxable_amount) AS taxable,
                           sum(l.cgst_amount) AS cgst, sum(l.sgst_amount) AS sgst, sum(l.igst_amount) AS igst,
                           sum(l.cess_amount) AS cess, sum(l.line_total) AS total
                    FROM sales_invoice_lines l JOIN sales_invoices i ON i.id = l.invoice_id
                    WHERE i.organization_id = :orgId AND i.store_id IN (:stores) AND i.invoice_date BETWEEN :from AND :to
                    GROUP BY l.hsn_code, l.gst_rate""";
            return new Query(sql, p, "hsn_code, gst_rate");
        }
    }

    /** Sales of scheduled drugs (H, H1, X, narcotic) with the prescription confirmation. */
    @Component
    static class ScheduledDrugs extends BaseReport {

        ScheduledDrugs() {
            super("SCHEDULED_DRUG_SALES", "Scheduled drug sales", "Schedule H, H1, X and narcotic sales with batch and buyer",
                    Area.EXPIRY, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.dateRange(), Parameter.store(),
                    Parameter.select("schedule", "Schedule", "ALL", new Option("ALL", "H, H1, X and narcotic"),
                            new Option("H", "H"), new Option("H1", "H1"), new Option("X", "X"),
                            new Option("NARCOTIC", "Narcotic")));
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return List.of(Column.date("invoice_date", "Date"), Column.text("invoice_no", "Bill"),
                    Column.text("store", "Store"), Column.text("customer", "Customer"), Column.text("mobile", "Mobile"),
                    Column.text("product", "Product"), Column.text("schedule", "Schedule"),
                    Column.text("batch_no", "Batch"), Column.qty("quantity", "Quantity"),
                    Column.text("prescription", "Prescription seen"));
        }

        @Override
        public Query query(Scope scope, Params params) {
            String schedule = params.choice("schedule", "ALL", Set.of("ALL", "H", "H1", "X", "NARCOTIC"));
            Map<String, Object> p = scopeParams(scope);
            p.put("from", params.from());
            p.put("to", params.to());
            p.put("schedules", "ALL".equals(schedule) ? List.of("H", "H1", "X", "NARCOTIC") : List.of(schedule));
            String sql = """
                    SELECT i.invoice_date, i.invoice_no, s.name AS store, coalesce(i.customer_name, 'Walk-in') AS customer,
                           i.customer_mobile AS mobile, pr.name || coalesce(' ' || pr.strength, '') AS product,
                           l.schedule, b.batch_no, l.quantity,
                           CASE WHEN i.prescription_confirmed THEN 'Yes' ELSE 'No' END AS prescription,
                           i.created_at, l.line_no
                    FROM sales_invoice_lines l JOIN sales_invoices i ON i.id = l.invoice_id
                    JOIN products pr ON pr.id = l.product_id JOIN stock_batches b ON b.id = l.batch_id
                    JOIN stores s ON s.id = i.store_id
                    WHERE i.organization_id = :orgId AND i.store_id IN (:stores) AND i.invoice_date BETWEEN :from AND :to
                      AND l.schedule IN (:schedules)""";
            return new Query(sql, p, "invoice_date, created_at, line_no");
        }
    }
}
