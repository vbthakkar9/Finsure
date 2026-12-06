package com.finsure.pharmacy.reports;

import com.finsure.reporting.ReportModel.Area;
import com.finsure.reporting.ReportModel.Column;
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

/** Purchase reports over posted invoices (by received date): register, analysis, returns, price history. */
final class PurchaseReports {

    private PurchaseReports() {
    }

    static final String VIEW = "PURCHASE_VIEW";

    @Component
    static class Register extends BaseReport {

        Register() {
            super("PURCHASE_REGISTER", "Purchase register (GST)",
                    "Every posted supplier bill with GST split, paid and outstanding", Area.PURCHASE, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.dateRange(), Parameter.store(),
                    Parameter.of("supplierId", "Supplier", ParameterType.SUPPLIER));
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return List.of(Column.text("doc_no", "Our number"), Column.date("received_date", "Received"),
                    Column.text("supplier_invoice_no", "Bill"), Column.date("supplier_invoice_date", "Bill date"),
                    Column.text("supplier", "Supplier"), Column.text("gstin", "Supplier GSTIN"),
                    Column.text("store", "Store"), Column.money("taxable", "Taxable"), Column.money("cgst", "CGST"),
                    Column.money("sgst", "SGST"), Column.money("igst", "IGST"), Column.money("cess", "Cess"),
                    Column.money("net", "Total"), Column.money("paid", "Paid"), Column.money("returned", "Returned"),
                    Column.money("outstanding", "Outstanding"));
        }

        @Override
        public Query query(Scope scope, Params params) {
            SqlFilter f = new SqlFilter()
                    .always("i.organization_id = :orgId").always("i.store_id IN (:stores)").always("i.status = 'POSTED'")
                    .always("i.received_date BETWEEN :from AND :to")
                    .when(params.uuid("supplierId"), "i.supplier_id = :supplierId", "supplierId");
            Map<String, Object> p = scopeParams(scope);
            p.putAll(f.params());
            p.put("from", params.from());
            p.put("to", params.to());
            String sql = """
                    SELECT i.doc_no, i.received_date, i.supplier_invoice_no, i.supplier_invoice_date, su.name AS supplier,
                           su.gstin, s.name AS store, i.taxable_amount AS taxable, i.cgst_amount AS cgst,
                           i.sgst_amount AS sgst, i.igst_amount AS igst, i.cess_amount AS cess, i.net_amount AS net,
                           i.paid_amount AS paid, i.returned_amount AS returned,
                           greatest(i.net_amount - i.paid_amount - i.returned_amount, 0) AS outstanding
                    FROM purchase_invoices i JOIN suppliers su ON su.id = i.supplier_id JOIN stores s ON s.id = i.store_id"""
                    + f.where();
            return new Query(sql, p, "received_date, doc_no");
        }
    }

    @Component
    static class Analysis extends BaseReport {

        static final Set<String> GROUPS = Set.of("SUPPLIER", "PRODUCT", "MANUFACTURER");

        Analysis() {
            super("PURCHASE_ANALYSIS", "Purchase analysis", "Purchases by supplier, product or manufacturer",
                    Area.PURCHASE, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.dateRange(), Parameter.store(),
                    Parameter.select("groupBy", "Group by", "SUPPLIER", new Option("SUPPLIER", "Supplier"),
                            new Option("PRODUCT", "Product"), new Option("MANUFACTURER", "Manufacturer")));
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            String g = params.choice("groupBy", "SUPPLIER", GROUPS);
            return List.of(Column.text("name", switch (g) { case "PRODUCT" -> "Product"; case "MANUFACTURER" ->
                            "Manufacturer"; default -> "Supplier"; }),
                    Column.number("invoices", "Bills", false), Column.qty("quantity", "Quantity"),
                    Column.qty("free_quantity", "Free"), Column.money("taxable", "Taxable"), Column.money("gst", "GST"),
                    Column.money("net", "Total"));
        }

        @Override
        public Query query(Scope scope, Params params) {
            String g = params.choice("groupBy", "SUPPLIER", GROUPS);
            String name = switch (g) {
                case "PRODUCT" -> "pr.name || coalesce(' ' || pr.strength, '')";
                case "MANUFACTURER" -> "coalesce(m.name, 'No manufacturer')";
                default -> "su.name";
            };
            Map<String, Object> p = scopeParams(scope);
            p.put("from", params.from());
            p.put("to", params.to());
            String sql = """
                    SELECT %s AS name, count(DISTINCT i.id) AS invoices, sum(l.quantity) AS quantity,
                           sum(l.free_quantity) AS free_quantity, sum(l.taxable_amount) AS taxable,
                           sum(l.cgst_amount + l.sgst_amount + l.igst_amount + l.cess_amount) AS gst,
                           sum(l.line_total) AS net
                    FROM purchase_invoice_lines l JOIN purchase_invoices i ON i.id = l.invoice_id
                    JOIN suppliers su ON su.id = i.supplier_id JOIN products pr ON pr.id = l.product_id
                    LEFT JOIN manufacturers m ON m.id = pr.manufacturer_id
                    WHERE i.organization_id = :orgId AND i.store_id IN (:stores) AND i.status = 'POSTED'
                      AND i.received_date BETWEEN :from AND :to
                    GROUP BY 1""".formatted(name);
            return new Query(sql, p, "net DESC, name");
        }
    }

    @Component
    static class Returns extends BaseReport {

        Returns() {
            super("PURCHASE_RETURNS", "Purchase returns (debit notes)", "Goods returned to suppliers",
                    Area.PURCHASE, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.dateRange(), Parameter.store(),
                    Parameter.of("supplierId", "Supplier", ParameterType.SUPPLIER));
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return List.of(Column.text("doc_no", "Debit note"), Column.date("return_date", "Date"),
                    Column.text("supplier", "Supplier"), Column.text("store", "Store"),
                    Column.text("invoice", "Against bill"), Column.text("reason", "Reason"),
                    Column.money("taxable", "Taxable"), Column.money("gst", "GST"), Column.money("net", "Amount"));
        }

        @Override
        public Query query(Scope scope, Params params) {
            SqlFilter f = new SqlFilter()
                    .always("r.organization_id = :orgId").always("r.store_id IN (:stores)").always("r.status = 'POSTED'")
                    .always("r.return_date BETWEEN :from AND :to")
                    .when(params.uuid("supplierId"), "r.supplier_id = :supplierId", "supplierId");
            Map<String, Object> p = scopeParams(scope);
            p.putAll(f.params());
            p.put("from", params.from());
            p.put("to", params.to());
            String sql = """
                    SELECT r.doc_no, r.return_date, su.name AS supplier, s.name AS store,
                           i.doc_no || ' / ' || i.supplier_invoice_no AS invoice, r.reason, r.taxable_amount AS taxable,
                           r.cgst_amount + r.sgst_amount + r.igst_amount + r.cess_amount AS gst, r.net_amount AS net
                    FROM purchase_returns r JOIN suppliers su ON su.id = r.supplier_id JOIN stores s ON s.id = r.store_id
                    JOIN purchase_invoices i ON i.id = r.invoice_id""" + f.where();
            return new Query(sql, p, "return_date, doc_no");
        }
    }

    /** Purchase rates over time, by product and supplier. */
    @Component
    static class PriceHistory extends BaseReport {

        PriceHistory() {
            super("PURCHASE_PRICE_HISTORY", "Purchase price history",
                    "Rates, discounts and cost per pack paid to each supplier", Area.PURCHASE, VIEW);
        }

        @Override
        public List<Parameter> parameters() {
            return List.of(Parameter.dateRange(), Parameter.store(),
                    Parameter.of("productId", "Product", ParameterType.PRODUCT),
                    Parameter.of("supplierId", "Supplier", ParameterType.SUPPLIER));
        }

        @Override
        public List<Column> columns(Params params, boolean canSeeCost) {
            return List.of(Column.date("received_date", "Received"), Column.text("product", "Product"),
                    Column.text("supplier", "Supplier"), Column.text("doc_no", "Bill"), Column.text("batch_no", "Batch"),
                    new Column("quantity", "Quantity", com.finsure.reporting.ReportModel.ColumnType.QTY, false),
                    new Column("free_quantity", "Free", com.finsure.reporting.ReportModel.ColumnType.QTY, false),
                    new Column("rate", "Rate", com.finsure.reporting.ReportModel.ColumnType.MONEY, false),
                    Column.percent("discount_percent", "Discount %"),
                    new Column("cost_price", "Cost / pack", com.finsure.reporting.ReportModel.ColumnType.MONEY, false),
                    new Column("mrp", "MRP", com.finsure.reporting.ReportModel.ColumnType.MONEY, false));
        }

        @Override
        public Query query(Scope scope, Params params) {
            SqlFilter f = new SqlFilter()
                    .always("i.organization_id = :orgId").always("i.store_id IN (:stores)").always("i.status = 'POSTED'")
                    .always("i.received_date BETWEEN :from AND :to")
                    .when(params.uuid("productId"), "l.product_id = :productId", "productId")
                    .when(params.uuid("supplierId"), "i.supplier_id = :supplierId", "supplierId");
            Map<String, Object> p = scopeParams(scope);
            p.putAll(f.params());
            p.put("from", params.from());
            p.put("to", params.to());
            String sql = """
                    SELECT i.received_date, pr.name || coalesce(' ' || pr.strength, '') AS product, su.name AS supplier,
                           i.supplier_invoice_no AS doc_no, l.batch_no, l.quantity, l.free_quantity, l.rate,
                           l.discount_percent, l.cost_price, l.mrp, l.line_no
                    FROM purchase_invoice_lines l JOIN purchase_invoices i ON i.id = l.invoice_id
                    JOIN products pr ON pr.id = l.product_id JOIN suppliers su ON su.id = i.supplier_id""" + f.where();
            return new Query(sql, p, "product, received_date DESC, line_no");
        }
    }
}
