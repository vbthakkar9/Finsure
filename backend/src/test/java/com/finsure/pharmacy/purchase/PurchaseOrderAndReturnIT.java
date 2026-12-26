package com.finsure.pharmacy.purchase;

import com.fasterxml.jackson.databind.JsonNode;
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

/** Purchase orders received by invoices, and purchase returns (mandatory scenario 16, purchase side). */
class PurchaseOrderAndReturnIT extends PurchaseTestSupport {

    @Test
    void ordersAreReceivedByInvoices() throws Exception {
        Owner owner = registerOwner("Order Pharma");
        UUID supplier = supplier(owner, "Order Supplier", "24", 0);
        UUID p = product(owner, "Ordered Product");

        Map<String, Object> order = new HashMap<>();
        order.put("supplierId", supplier);
        order.put("lines", List.of(Map.of("productId", p, "quantity", 10, "rate", 30)));
        JsonNode draft = dataOf(postAs(owner.cookie(), owner.orgId(), owner.storeId(), ORDERS, order)
                .andExpect(status().isCreated()));
        assertThat(draft.get("poNo").asText()).startsWith("PO/");
        assertThat(draft.get("estimatedTotal").decimalValue()).isEqualByComparingTo("300");

        // A draft order can't be received.
        String poLine = draft.get("lines").get(0).get("id").asText();
        Map<String, Object> early = invoice(supplier, "OR-0", List.of(withPo(invLine(p, "OR0", 4, 0, 30, 0), poLine)));
        early.put("purchaseOrderId", draft.get("id").asText());
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), INVOICES, early)
                .andExpect(jsonPath("$.error.code", is("INVALID_REFERENCE")));

        JsonNode placed = act(owner.cookie(), owner, ORDERS, draft, "place");
        assertThat(placed.get("status").asText()).isEqualTo("ORDERED");

        Map<String, Object> first = invoice(supplier, "OR-1", List.of(withPo(invLine(p, "OR1", 4, 0, 30, 0), poLine)));
        first.put("purchaseOrderId", draft.get("id").asText());
        postedInvoice(owner, first);
        JsonNode partial = dataOf(getAs(owner.cookie(), owner.orgId(), owner.storeId(), ORDERS + "/" + draft.get("id").asText()));
        assertThat(partial.get("status").asText()).isEqualTo("PARTIALLY_RECEIVED");
        assertThat(partial.get("lines").get(0).get("pendingQuantity").decimalValue()).isEqualByComparingTo("6");
        assertThat(partial.get("actions").get("cancel").asBoolean()).isFalse();

        Map<String, Object> second = invoice(supplier, "OR-2", List.of(withPo(invLine(p, "OR2", 6, 0, 30, 0), poLine)));
        second.put("purchaseOrderId", draft.get("id").asText());
        postedInvoice(owner, second);
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), ORDERS + "/" + draft.get("id").asText())
                .andExpect(jsonPath("$.data.status", is("RECEIVED")));
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), ORDERS + "?open=true")
                .andExpect(jsonPath("$.data.totalItems", is(0)));
    }

    @Test
    void compositionStoreCarriesGstInStockCostButNotInReturns() throws Exception {
        Owner owner = registerOwner("Composition Purchase Pharma");
        setGstScheme(owner, "COMPOSITION");
        UUID supplier = supplier(owner, "Composition Supplier", "24", 0);
        UUID p = product(owner, "Composition Product");

        // 10 + 2 free at 30 less 10%: taxable 270, GST 5% 13.50, total 283.50. No input tax credit,
        // so the stock cost is 283.50 / 12 = 23.63 per pack (a regular store's would be 22.50).
        JsonNode invoice = postedInvoice(owner, invoice(supplier, "CP-1", List.of(invLine(p, "CP1", 10, 2, 30, 10))));
        assertThat(invoice.get("taxableAmount").decimalValue()).isEqualByComparingTo("270");
        assertThat(invoice.get("netAmount").decimalValue()).isEqualByComparingTo("284");
        UUID batch = batchId(owner.storeId(), p, "CP1");
        assertThat(jdbc.queryForObject("SELECT cost_price FROM stock_batches WHERE id = ?", java.math.BigDecimal.class, batch))
                .isEqualByComparingTo("23.63");

        // The debit note still charges GST on the taxable value only: 4 × 22.50 = 90 + 4.50 GST -> 95.
        String lineId = invoice.get("lines").get(0).get("id").asText();
        JsonNode draft = dataOf(postAs(owner.cookie(), owner.orgId(), owner.storeId(), RETURNS,
                Map.of("invoiceId", invoice.get("id").asText(), "lines", List.of(Map.of("invoiceLineId", lineId, "quantity", 4))))
                .andExpect(status().isCreated()));
        assertThat(draft.get("taxableAmount").decimalValue()).isEqualByComparingTo("90");
        assertThat(draft.get("netAmount").decimalValue()).isEqualByComparingTo("95");
    }

    @Test
    void returnsReduceStockInvoiceAndPayable() throws Exception {
        Owner owner = registerOwner("Return Pharma");
        UUID supplier = supplier(owner, "Return Supplier", "24", 0);
        UUID p = product(owner, "Returned Product");
        JsonNode invoice = postedInvoice(owner, invoice(supplier, "RT-1", List.of(invLine(p, "RT1", 10, 2, 30, 10))));
        String lineId = invoice.get("lines").get(0).get("id").asText();
        UUID batch = batchId(owner.storeId(), p, "RT1");

        // More than bought is refused.
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), RETURNS,
                Map.of("invoiceId", invoice.get("id").asText(), "lines", List.of(Map.of("invoiceLineId", lineId, "quantity", 13))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("RETURN_EXCEEDS_INVOICE")));

        // Return 4 packs at the cost of 22.50: taxable 90, CGST 2.25, SGST 2.25, net 94.50 -> 95 (rounded).
        JsonNode draft = dataOf(postAs(owner.cookie(), owner.orgId(), owner.storeId(), RETURNS,
                Map.of("invoiceId", invoice.get("id").asText(), "reason", "Near expiry",
                        "lines", List.of(Map.of("invoiceLineId", lineId, "quantity", 4))))
                .andExpect(status().isCreated()));
        assertThat(draft.get("taxableAmount").decimalValue()).isEqualByComparingTo("90");
        assertThat(draft.get("netAmount").decimalValue()).isEqualByComparingTo("95");
        assertThat(batchQty(batch)).isEqualByComparingTo("12");

        JsonNode posted = act(owner.cookie(), owner, RETURNS, draft, "post");
        assertThat(posted.get("status").asText()).isEqualTo("POSTED");
        assertThat(batchQty(batch)).isEqualByComparingTo("8");
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/ledger?batchId=" + batch)
                .andExpect(jsonPath("$.data.items[0].movementType", is("PURCHASE_RETURN")))
                .andExpect(jsonPath("$.data.items[0].quantity", is(-4.0)));
        JsonNode after = dataOf(getAs(owner.cookie(), owner.orgId(), owner.storeId(), INVOICES + "/" + invoice.get("id").asText()));
        assertThat(after.get("returnedAmount").decimalValue()).isEqualByComparingTo("95");
        assertThat(after.get("outstanding").decimalValue()).isEqualByComparingTo("189"); // 284 - 95
        assertThat(after.get("lines").get(0).get("returnableQuantity").decimalValue()).isEqualByComparingTo("8");
        assertThat(supplierBalance(supplier)).isEqualByComparingTo("189");

        // Stock already gone can't be returned: write off 7 of the 8 left, then try to return 2.
        setConfig(owner, "ORGANIZATION", owner.orgId(), "inventory.adjustment_requires_approval", false);
        action(owner.cookie(), owner, owner.storeId(),
                createDoc(owner.cookie(), owner, owner.storeId(), doc("WRITE_OFF", List.of(batchLine(p, batch, 7, "DAMAGED")))),
                "submit");
        JsonNode tooMany = dataOf(postAs(owner.cookie(), owner.orgId(), owner.storeId(), RETURNS,
                Map.of("invoiceId", invoice.get("id").asText(), "lines", List.of(Map.of("invoiceLineId", lineId, "quantity", 2))))
                .andExpect(status().isCreated()));
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), RETURNS + "/" + tooMany.get("id").asText() + "/post",
                Map.of("version", tooMany.get("version").asLong()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("INSUFFICIENT_STOCK")));

        // Past the return window.
        jdbc.update("UPDATE purchase_invoices SET received_date = ? WHERE id = ?::uuid",
                LocalDate.now().minusDays(181), invoice.get("id").asText());
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), RETURNS,
                Map.of("invoiceId", invoice.get("id").asText(), "lines", List.of(Map.of("invoiceLineId", lineId, "quantity", 1))))
                .andExpect(jsonPath("$.error.code", is("RETURN_WINDOW_PASSED")));
    }

    private static Map<String, Object> withPo(Map<String, Object> line, String poLineId) {
        line.put("poLineId", poLineId);
        return line;
    }
}
