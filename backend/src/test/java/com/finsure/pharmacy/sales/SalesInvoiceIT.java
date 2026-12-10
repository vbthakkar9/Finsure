package com.finsure.pharmacy.sales;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SalesInvoiceIT extends SalesTestSupport {

    @Test
    void cashAndUpiSaleWithInclusiveGstMovesStockOnce() throws Exception {
        Owner owner = registerOwner("Billing Pharma");
        UUID p = product(owner, "Billed Product");
        UUID batch = openingStock(owner, owner.storeId(), p, "SB1", LocalDate.now().plusYears(1), 10, 30);

        // 2 x 45 = 90, 10% off = 81 including 5% GST: taxable 77.14, CGST 1.93, SGST 1.93.
        Map<String, Object> body = sale(List.of(line(p, batch, 2, 10)), List.of(pay("CASH", 50), pay("UPI", 31)));
        JsonNode inv = sold(owner, body);
        assertThat(inv.get("invoiceNo").asText()).startsWith("INV/");
        assertThat(inv.get("taxMode").asText()).isEqualTo("INTRA");
        assertThat(inv.get("grossAmount").decimalValue()).isEqualByComparingTo("90");
        assertThat(inv.get("discountAmount").decimalValue()).isEqualByComparingTo("9");
        assertThat(inv.get("taxableAmount").decimalValue()).isEqualByComparingTo("77.14");
        assertThat(inv.get("cgstAmount").decimalValue()).isEqualByComparingTo("1.93");
        assertThat(inv.get("sgstAmount").decimalValue()).isEqualByComparingTo("1.93");
        assertThat(inv.get("netAmount").decimalValue()).isEqualByComparingTo("81");
        assertThat(inv.get("payments").size()).isEqualTo(2);
        assertThat(inv.get("seller").get("storeName").asText()).isEqualTo("Billing Pharma Main");
        assertThat(inv.get("taxSummary").get(0).get("hsnCode").asText()).isEqualTo("30049099");
        assertThat(batchQty(batch)).isEqualByComparingTo("8");
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/ledger?batchId=" + batch)
                .andExpect(jsonPath("$.data.items[0].movementType", is("SALE")))
                .andExpect(jsonPath("$.data.items[0].quantity", is(-2.0)));

        // The same request again (a double click or a retry) returns the same invoice.
        JsonNode again = sold(owner, body);
        assertThat(again.get("id").asText()).isEqualTo(inv.get("id").asText());
        assertThat(batchQty(batch)).isEqualByComparingTo("8");

        getAs(owner.cookie(), owner.orgId(), owner.storeId(), SALES + "?mode=UPI")
                .andExpect(jsonPath("$.data.totalItems", is(1)))
                .andExpect(jsonPath("$.data.items[0].paymentModes", is("CASH, UPI")));
    }

    @Test
    void refusalsAtTheCounter() throws Exception {
        Owner owner = registerOwner("Counter Rules Pharma");
        UUID p = product(owner, "Rules Product");
        UUID batch = openingStock(owner, owner.storeId(), p, "RB1", LocalDate.now().plusYears(1), 10, 30);

        sell(owner.cookie(), owner, sale(List.of(line(p, batch, 1, 0)), List.of(pay("CASH", 40))))
                .andExpect(jsonPath("$.error.code", is("PAYMENT_MISMATCH")));
        sell(owner.cookie(), owner, sale(List.of(line(p, batch, 11, 0)), List.of(pay("CASH", 495))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("INSUFFICIENT_STOCK")));
        sell(owner.cookie(), owner, sale(List.of(line(p, batch, 1.5, 0)), List.of(pay("CASH", 68))))
                .andExpect(jsonPath("$.error.code", is("QUANTITY_NOT_WHOLE")));

        // Discount above the maximum (10%) needs a manager.
        Cookie operator = storeMemberWithRole(owner, owner.storeId(), "BILLING_OPERATOR", "cashier");
        sell(operator, owner, sale(List.of(line(p, batch, 1, 20)), List.of(pay("CASH", 36))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code", is("DISCOUNT_NOT_ALLOWED")));
        sold(owner, sale(List.of(line(p, batch, 1, 20)), List.of(pay("CASH", 36))));

        // A tender the store doesn't take.
        setConfig(owner, "STORE", owner.storeId(), "billing.payment_methods", List.of("CASH"));
        sell(owner.cookie(), owner, sale(List.of(line(p, batch, 1, 0)), List.of(pay("UPI", 45))))
                .andExpect(jsonPath("$.error.code", is("PAYMENT_METHOD_DISABLED")));

        // An expired batch is never sold.
        jdbc.update("UPDATE stock_batches SET expiry_date = ?, mfg_date = NULL WHERE id = ?", LocalDate.now().minusDays(1), batch);
        sell(owner.cookie(), owner, sale(List.of(line(p, batch, 1, 0)), List.of(pay("CASH", 45))))
                .andExpect(jsonPath("$.error.code", is("BATCH_EXPIRED")))
                .andExpect(jsonPath("$.error.fieldErrors[0].field", is("lines.0.batchId")));

        // A product the store doesn't sell.
        UUID q = product(owner, "Not Here Product");
        UUID qb = openingStock(owner, owner.storeId(), q, "NH1", LocalDate.now().plusYears(1), 5, 30);
        Map<String, Object> setting = new HashMap<>();
        setting.put("active", false);
        putAs(owner.cookie(), owner.orgId(), null, "/api/v1/products/" + q + "/store-settings/" + owner.storeId(), setting)
                .andExpect(status().isOk());
        sell(owner.cookie(), owner, sale(List.of(line(q, qb, 1, 0)), List.of(pay("CASH", 45))))
                .andExpect(jsonPath("$.error.code", is("NOT_SOLD_HERE")));
    }

    @Test
    void fefoAndPrescriptionRules() throws Exception {
        Owner owner = registerOwner("FEFO Pharma");
        Map<String, Object> rx = productRequest(owner, "Rx Product");
        rx.put("schedule", "H");
        rx.put("prescriptionRequired", true);
        UUID p = UUID.fromString(createProduct(owner, rx).get("id").asText());
        UUID early = openingStock(owner, owner.storeId(), p, "EARLY", LocalDate.now().plusMonths(6), 2, 30);
        UUID late = openingStock(owner, owner.storeId(), p, "LATE", LocalDate.now().plusYears(2), 10, 30);

        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/sales/allocate?productId=" + p + "&quantity=3")
                .andExpect(jsonPath("$.data.length()", is(2)))
                .andExpect(jsonPath("$.data[0].batchNo", is("EARLY")))
                .andExpect(jsonPath("$.data[0].quantity", is(2.0)))
                .andExpect(jsonPath("$.data[1].batchNo", is("LATE")))
                .andExpect(jsonPath("$.data[1].quantity", is(1.0)));
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/sales/products?q=rx")
                .andExpect(jsonPath("$.data[0].stock", is(12.0)))
                .andExpect(jsonPath("$.data[0].prescriptionRequired", is(true)));

        Map<String, Object> noRx = sale(List.of(line(p, early, 1, 0)), List.of(pay("CASH", 45)));
        sell(owner.cookie(), owner, noRx).andExpect(jsonPath("$.error.code", is("PRESCRIPTION_REQUIRED")));

        Cookie operator = storeMemberWithRole(owner, owner.storeId(), "BILLING_OPERATOR", "fefo");
        Map<String, Object> skip = sale(List.of(line(p, late, 1, 0)), List.of(pay("CASH", 45)));
        skip.put("prescriptionConfirmed", true);
        sell(operator, owner, skip).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code", is("MANUAL_BATCH_NOT_ALLOWED")));

        // Taking all of the early batch first makes the later batch the FEFO choice.
        Map<String, Object> both = sale(List.of(line(p, early, 2, 0), line(p, late, 1, 0)), List.of(pay("CASH", 135)));
        both.put("prescriptionConfirmed", true);
        JsonNode ok = dataOf(sell(operator, owner, both).andExpect(status().isCreated()));
        assertThat(ok.get("prescriptionConfirmed").asBoolean()).isTrue();
        assertThat(ok.get("lines").get(1).get("manualBatch").asBoolean()).isFalse();

        // A manager may choose a batch by hand; the line is flagged.
        UUID other = openingStock(owner, owner.storeId(), p, "OTHER", LocalDate.now().plusYears(3), 3, 30);
        Map<String, Object> manual = sale(List.of(line(p, other, 1, 0)), List.of(pay("CASH", 45)));
        manual.put("prescriptionConfirmed", true);
        assertThat(sold(owner, manual).get("lines").get(0).get("manualBatch").asBoolean()).isTrue();
    }

    @Test
    void interStateBusinessCustomerIsChargedIgst() throws Exception {
        Owner owner = registerOwner("IGST Pharma");
        UUID p = product(owner, "IGST Product");
        UUID batch = openingStock(owner, owner.storeId(), p, "IG1", LocalDate.now().plusYears(1), 10, 30);
        UUID hospital = customer(owner, "Mumbai Clinic", 0, "27");
        Map<String, Object> body = sale(List.of(line(p, batch, 2, 0)), List.of(pay("CASH", 90)));
        body.put("customerId", hospital);
        JsonNode inv = sold(owner, body);
        assertThat(inv.get("taxMode").asText()).isEqualTo("INTER");
        assertThat(inv.get("placeOfSupply").asText()).isEqualTo("27");
        assertThat(inv.get("igstAmount").decimalValue()).isEqualByComparingTo("4.29");
        assertThat(inv.get("cgstAmount").decimalValue()).isEqualByComparingTo("0");
        assertThat(inv.get("customerName").asText()).isEqualTo("Mumbai Clinic");
    }

    @Test
    void compositionAndUnregisteredStoresBillWithoutTax() throws Exception {
        Owner owner = registerOwner("Scheme Pharma");
        UUID p = product(owner, "Scheme Product");
        UUID batch = openingStock(owner, owner.storeId(), p, "SC1", LocalDate.now().plusYears(1), 10, 30);
        // The store bills under its own GSTIN (any PAN) and the legal name of that GSTIN.
        String storeGstin = gstin("24", randomPan());
        setGstScheme(owner, "REGULAR", storeGstin, "Scheme Pharma Partners");
        JsonNode regular = sold(owner, sale(List.of(line(p, batch, 1, 0)), List.of(pay("CASH", 45))));
        assertThat(regular.get("gstScheme").asText()).isEqualTo("REGULAR");
        assertThat(regular.get("seller").get("gstin").asText()).isEqualTo(storeGstin);
        assertThat(regular.get("seller").get("legalName").asText()).isEqualTo("Scheme Pharma Partners");
        assertThat(regular.get("seller").get("stateCode").asText()).isEqualTo("24");
        assertThat(regular.get("cgstAmount").decimalValue()).isEqualByComparingTo("1.07");

        // Composition: same price, no tax, the seller's GSTIN still printed. Even an
        // inter-state business customer gets no IGST.
        setGstScheme(owner, "COMPOSITION");
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/sales/products?q=scheme")
                .andExpect(jsonPath("$.data[0].gstRate", is(0)));
        Map<String, Object> body = sale(List.of(line(p, batch, 2, 0)), List.of(pay("CASH", 90)));
        body.put("customerId", customer(owner, "Pune Clinic", 0, "27"));
        JsonNode composition = sold(owner, body);
        assertThat(composition.get("gstScheme").asText()).isEqualTo("COMPOSITION");
        assertThat(composition.get("taxMode").asText()).isEqualTo("INTRA");
        assertThat(composition.get("taxableAmount").decimalValue()).isEqualByComparingTo("90");
        assertThat(composition.get("cgstAmount").decimalValue()).isEqualByComparingTo("0");
        assertThat(composition.get("sgstAmount").decimalValue()).isEqualByComparingTo("0");
        assertThat(composition.get("igstAmount").decimalValue()).isEqualByComparingTo("0");
        assertThat(composition.get("netAmount").decimalValue()).isEqualByComparingTo("90");
        assertThat(composition.get("lines").get(0).get("gstRate").decimalValue()).isEqualByComparingTo("0");
        assertThat(composition.get("seller").get("gstin").asText()).isEqualTo(storeGstin);

        // Unregistered: no tax and no GSTIN on the bill.
        setGstScheme(owner, "UNREGISTERED");
        JsonNode unregistered = sold(owner, sale(List.of(line(p, batch, 1, 0)), List.of(pay("CASH", 45))));
        assertThat(unregistered.get("gstScheme").asText()).isEqualTo("UNREGISTERED");
        assertThat(unregistered.get("cgstAmount").decimalValue()).isEqualByComparingTo("0");
        assertThat(unregistered.get("netAmount").decimalValue()).isEqualByComparingTo("45");
        assertThat(unregistered.get("seller").get("gstin").isNull()).isTrue();

        // Old bills keep the scheme they were issued under.
        JsonNode old = dataOf(getAs(owner.cookie(), owner.orgId(), owner.storeId(), SALES + "/" + regular.get("id").asText()));
        assertThat(old.get("gstScheme").asText()).isEqualTo("REGULAR");
        assertThat(old.get("cgstAmount").decimalValue()).isEqualByComparingTo("1.07");

        // A return of a tax-free bill has no tax either.
        JsonNode cn = dataOf(postAs(owner.cookie(), owner.orgId(), owner.storeId(), SALES_RETURNS,
                Map.of("invoiceId", composition.get("id").asText(), "refundMode", "CASH",
                        "lines", List.of(Map.of("invoiceLineId", composition.get("lines").get(0).get("id").asText(),
                                "quantity", 1))))
                .andExpect(status().isCreated()));
        assertThat(cn.get("taxableAmount").decimalValue()).isEqualByComparingTo("45");
        assertThat(cn.get("netAmount").decimalValue()).isEqualByComparingTo("45");
    }

    @Test
    void creditSalesRespectTheLimit() throws Exception {
        Owner owner = registerOwner("Credit Pharma");
        UUID p = product(owner, "Credit Product");
        UUID batch = openingStock(owner, owner.storeId(), p, "CR1", LocalDate.now().plusYears(1), 10, 30);
        UUID regular = customer(owner, "Regular Customer", 100, null);

        sell(owner.cookie(), owner, sale(List.of(line(p, batch, 1, 0)), List.of(pay("CREDIT", 45))))
                .andExpect(jsonPath("$.error.code", is("CUSTOMER_REQUIRED")));

        Map<String, Object> first = sale(List.of(line(p, batch, 2, 0)), List.of(pay("CASH", 10), pay("CREDIT", 80)));
        first.put("customerId", regular);
        JsonNode inv = sold(owner, first);
        assertThat(inv.get("creditAmount").decimalValue()).isEqualByComparingTo("80");
        assertThat(inv.get("outstanding").decimalValue()).isEqualByComparingTo("80");
        assertThat(customerBalance(regular)).isEqualByComparingTo("80");
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/sales/customers/" + regular + "/account")
                .andExpect(jsonPath("$.data.available", is(20.0)));

        Map<String, Object> second = sale(List.of(line(p, batch, 1, 0)), List.of(pay("CREDIT", 45)));
        second.put("customerId", regular);
        sell(owner.cookie(), owner, second).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code", is("CREDIT_LIMIT_EXCEEDED")));

        setConfig(owner, "STORE", owner.storeId(), "billing.credit_sales_enabled", false);
        Map<String, Object> third = sale(List.of(line(p, batch, 1, 0)), List.of(pay("CASH", 25), pay("CREDIT", 20)));
        third.put("customerId", regular);
        sell(owner.cookie(), owner, third).andExpect(jsonPath("$.error.code", is("CREDIT_DISABLED")));
    }
}
