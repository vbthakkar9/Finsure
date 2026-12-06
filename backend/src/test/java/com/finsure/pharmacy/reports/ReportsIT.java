package com.finsure.pharmacy.reports;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.pharmacy.sales.SalesTestSupport;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportsIT extends SalesTestSupport {

    private final String today = LocalDate.now().toString();

    private JsonNode run(Cookie cookie, Owner owner, UUID storeId, String code, Map<String, String> params) throws Exception {
        return dataOf(postAs(cookie, owner.orgId(), storeId, "/api/v1/reports/" + code + "/run",
                Map.of("params", params, "page", 0, "size", 100)).andExpect(status().isOk()));
    }

    private Map<String, String> period(String... extra) {
        Map<String, String> p = new HashMap<>(Map.of("from", today, "to", today));
        for (int i = 0; i + 1 < extra.length; i += 2) {
            p.put(extra[i], extra[i + 1]);
        }
        return p;
    }

    private static List<String> keys(JsonNode page) {
        List<String> out = new ArrayList<>();
        page.get("columns").forEach(c -> out.add(c.get("key").asText()));
        return out;
    }

    /** Two bills (2 + 1 packs at 45, batch cost 30) and one pack returned for cash. */
    private UUID[] seedSales(Owner owner) throws Exception {
        UUID p = product(owner, "Report Product");
        UUID batch = openingStock(owner, owner.storeId(), p, "RP1", LocalDate.now().plusYears(1), 20, 30);
        JsonNode first = sold(owner, sale(List.of(line(p, batch, 2, 0)), List.of(pay("CASH", 90))));
        sold(owner, sale(List.of(line(p, batch, 1, 0)), List.of(pay("UPI", 45))));
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), SALES_RETURNS, Map.of("invoiceId", first.get("id").asText(),
                "refundMode", "CASH", "lines", List.of(Map.of("invoiceLineId", first.get("lines").get(0).get("id").asText(),
                        "quantity", 1)))).andExpect(status().isCreated());
        return new UUID[]{p, batch};
    }

    @Test
    void salesReportsAddUpToTheBills() throws Exception {
        Owner owner = registerOwner("Sales Report Pharma");
        seedSales(owner);

        JsonNode summary = run(owner.cookie(), owner, owner.storeId(), "SALES_SUMMARY", period());
        assertThat(summary.get("totalRows").asInt()).isEqualTo(1);
        JsonNode day = summary.get("rows").get(0);
        assertThat(day.get("bills").asInt()).isEqualTo(2);
        assertThat(day.get("net").decimalValue()).isEqualByComparingTo("135");
        assertThat(day.get("returns").decimalValue()).isEqualByComparingTo("45");
        assertThat(day.get("net_after_returns").decimalValue()).isEqualByComparingTo("90");
        assertThat(day.get("taxable").decimalValue()).isEqualByComparingTo("128.57");
        assertThat(day.get("cost").decimalValue()).isEqualByComparingTo("90");
        assertThat(day.get("margin").decimalValue()).isEqualByComparingTo("38.57");
        assertThat(summary.get("totals").get("net").decimalValue()).isEqualByComparingTo("135");

        JsonNode byProduct = run(owner.cookie(), owner, owner.storeId(), "SALES_ANALYSIS", period("groupBy", "PRODUCT"));
        assertThat(byProduct.get("rows").get(0).get("quantity").decimalValue()).isEqualByComparingTo("3");
        assertThat(byProduct.get("rows").get(0).get("returned").decimalValue()).isEqualByComparingTo("1");
        JsonNode byMode = run(owner.cookie(), owner, owner.storeId(), "SALES_ANALYSIS", period("groupBy", "PAYMENT_MODE"));
        assertThat(keys(byMode)).containsExactly("name", "bills", "amount");
        assertThat(byMode.get("totals").get("amount").decimalValue()).isEqualByComparingTo("135");

        JsonNode register = run(owner.cookie(), owner, owner.storeId(), "SALES_REGISTER", period());
        assertThat(register.get("totalRows").asInt()).isEqualTo(2);
        BigDecimal gst = register.get("totals").get("cgst").decimalValue().add(register.get("totals").get("sgst").decimalValue());
        assertThat(register.get("totals").get("taxable").decimalValue().add(gst)).isEqualByComparingTo("135");

        JsonNode hsn = run(owner.cookie(), owner, owner.storeId(), "SALES_HSN", period());
        assertThat(hsn.get("rows").get(0).get("hsn_code").asText()).isEqualTo("30049099");
        assertThat(hsn.get("rows").get(0).get("quantity").decimalValue()).isEqualByComparingTo("3");

        // Without the valuation permission there are no cost or margin columns.
        Cookie operator = storeMemberWithRole(owner, owner.storeId(), "BILLING_OPERATOR", "rep");
        JsonNode noCost = run(operator, owner, owner.storeId(), "SALES_SUMMARY", period());
        assertThat(keys(noCost)).doesNotContain("cost", "margin", "margin_pct");
        List<String> codes = new ArrayList<>();
        dataOf(getAs(operator, owner.orgId(), owner.storeId(), "/api/v1/reports")).forEach(r -> codes.add(r.get("code").asText()));
        assertThat(codes).contains("SALES_SUMMARY", "STOCK_SUMMARY").doesNotContain("PURCHASE_REGISTER", "STOCK_VALUATION");
        postAs(operator, owner.orgId(), owner.storeId(), "/api/v1/reports/PURCHASE_REGISTER/run",
                Map.of("params", period())).andExpect(status().isForbidden());

        // Period validation
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/reports/SALES_SUMMARY/run", Map.of("params", Map.of()))
                .andExpect(jsonPath("$.error.code", is("PERIOD_REQUIRED")));
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/reports/SALES_SUMMARY/run",
                Map.of("params", Map.of("from", "2024-01-01", "to", today)))
                .andExpect(jsonPath("$.error.code", is("PERIOD_TOO_LONG")));
    }

    @Test
    void stockAndExpiryReports() throws Exception {
        Owner owner = registerOwner("Stock Report Pharma");
        UUID[] seeded = seedSales(owner);
        UUID p = seeded[0];

        JsonNode movement = run(owner.cookie(), owner, owner.storeId(), "STOCK_MOVEMENT", period());
        JsonNode row = movement.get("rows").get(0);
        assertThat(row.get("opening").decimalValue()).isEqualByComparingTo("0");
        assertThat(row.get("adjustments").decimalValue()).isEqualByComparingTo("20");
        assertThat(row.get("sales").decimalValue()).isEqualByComparingTo("3");
        assertThat(row.get("sales_returns").decimalValue()).isEqualByComparingTo("1");
        assertThat(row.get("closing").decimalValue()).isEqualByComparingTo(balanceQty(owner.storeId(), p));
        // Next period: everything so far is opening.
        String tomorrow = LocalDate.now().plusDays(1).toString();
        JsonNode later = run(owner.cookie(), owner, owner.storeId(), "STOCK_MOVEMENT", Map.of("from", tomorrow, "to", tomorrow));
        assertThat(later.get("rows").get(0).get("opening").decimalValue()).isEqualByComparingTo("18");

        JsonNode movers = run(owner.cookie(), owner, owner.storeId(), "STOCK_MOVERS", period("kind", "FAST"));
        assertThat(movers.get("rows").get(0).get("sold").decimalValue()).isEqualByComparingTo("3");

        // A product received long ago and never sold is dead stock.
        UUID idle = product(owner, "Idle Product");
        UUID idleBatch = openingStock(owner, owner.storeId(), idle, "ID1", LocalDate.now().plusYears(2), 5, 10);
        JsonNode notYet = run(owner.cookie(), owner, owner.storeId(), "DEAD_STOCK", Map.of("days", "90"));
        assertThat(notYet.get("totalRows").asInt()).isZero();
        jdbc.update("UPDATE stock_batches SET created_at = now() - interval '120 days' WHERE id = ?", idleBatch);
        JsonNode dead = run(owner.cookie(), owner, owner.storeId(), "DEAD_STOCK", Map.of("days", "90"));
        assertThat(dead.get("totalRows").asInt()).isEqualTo(1);
        assertThat(dead.get("rows").get(0).get("product").asText()).startsWith("Idle Product");

        // Expired stock grouped by supplier, and the batch-wise expiry list.
        jdbc.update("UPDATE stock_batches SET expiry_date = ?, mfg_date = NULL WHERE id = ?", LocalDate.now().minusDays(2), idleBatch);
        JsonNode bySupplier = run(owner.cookie(), owner, owner.storeId(), "SUPPLIER_EXPIRY", Map.of("bucket", "EXPIRED"));
        assertThat(bySupplier.get("rows").get(0).get("batches").asInt()).isEqualTo(1);
        assertThat(bySupplier.get("rows").get(0).get("value").decimalValue()).isEqualByComparingTo("50");
        JsonNode expiry = run(owner.cookie(), owner, owner.storeId(), "EXPIRY", Map.of("bucket", "EXPIRED"));
        assertThat(expiry.get("rows").get(0).get("days_left").asInt()).isEqualTo(-2);

        JsonNode valuation = run(owner.cookie(), owner, owner.storeId(), "STOCK_VALUATION", Map.of());
        assertThat(valuation.get("totals").get("fifo_value").decimalValue()).isEqualByComparingTo("590"); // 18 x 30 + 5 x 10
    }

    @Test
    void scheduledDrugAndPurchaseReports() throws Exception {
        Owner owner = registerOwner("Compliance Report Pharma");
        Map<String, Object> rx = productRequest(owner, "Rx Report Product");
        rx.put("schedule", "H1");
        rx.put("prescriptionRequired", true);
        UUID h1 = UUID.fromString(createProduct(owner, rx).get("id").asText());
        UUID plain = product(owner, "Plain Report Product");
        UUID supplier = supplier(owner, "Report Distributors", "24", 0);
        postedInvoice(owner, invoice(supplier, "RPT-1", List.of(invLine(h1, "H1B", 10, 0, 30, 0), invLine(plain, "PLB", 5, 0, 40, 0))));

        Map<String, Object> body = sale(List.of(line(h1, batchId(owner.storeId(), h1, "H1B"), 1, 0),
                line(plain, batchId(owner.storeId(), plain, "PLB"), 1, 0)), List.of(pay("CASH", 90)));
        body.put("prescriptionConfirmed", true);
        body.put("customerName", "Ravi Patel");
        sold(owner, body);
        JsonNode scheduled = run(owner.cookie(), owner, owner.storeId(), "SCHEDULED_DRUG_SALES", period());
        assertThat(scheduled.get("totalRows").asInt()).isEqualTo(1);
        assertThat(scheduled.get("rows").get(0).get("schedule").asText()).isEqualTo("H1");
        assertThat(scheduled.get("rows").get(0).get("customer").asText()).isEqualTo("Ravi Patel");
        assertThat(scheduled.get("rows").get(0).get("prescription").asText()).isEqualTo("Yes");

        JsonNode register = run(owner.cookie(), owner, owner.storeId(), "PURCHASE_REGISTER", period());
        assertThat(register.get("totals").get("net").decimalValue()).isEqualByComparingTo("525"); // 300 + 200 + 5% GST
        assertThat(register.get("rows").get(0).get("outstanding").decimalValue()).isEqualByComparingTo("525");
        JsonNode bySupplier = run(owner.cookie(), owner, owner.storeId(), "PURCHASE_ANALYSIS", period("groupBy", "SUPPLIER"));
        assertThat(bySupplier.get("rows").get(0).get("name").asText()).isEqualTo("Report Distributors");
        assertThat(bySupplier.get("rows").get(0).get("quantity").decimalValue()).isEqualByComparingTo("15");
        JsonNode prices = run(owner.cookie(), owner, owner.storeId(), "PURCHASE_PRICE_HISTORY", period("productId", h1.toString()));
        assertThat(prices.get("totalRows").asInt()).isEqualTo(1);
        assertThat(prices.get("rows").get(0).get("rate").decimalValue()).isEqualByComparingTo("30");

        // Another tenant can't name this organization's store.
        Owner other = registerOwner("Other Report Pharma");
        postAs(other.cookie(), other.orgId(), null, "/api/v1/reports/SALES_SUMMARY/run",
                Map.of("params", period("storeId", owner.storeId().toString()))).andExpect(status().isForbidden());
        JsonNode empty = run(other.cookie(), other, null, "SALES_SUMMARY", period());
        assertThat(empty.get("totalRows").asInt()).isZero();
    }
}
