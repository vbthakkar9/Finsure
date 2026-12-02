package com.finsure.pharmacy.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OpeningStockIT extends InventoryTestSupport {

    @Test
    void openingStockCreatesBatchesMovementsAndBalances() throws Exception {
        Owner owner = registerOwner("Opening Pharma");
        UUID p = product(owner, "Dolo 650");
        LocalDate expiry = LocalDate.now().plusYears(1);

        JsonNode doc = createDoc(owner.cookie(), owner, owner.storeId(), doc("OPENING", List.of(
                newBatch(p, "B1", expiry, 10, 30.00), newBatch(p, "B2", expiry.plusMonths(6), 5, 36.00))));
        assertThat(doc.get("status").asText()).isEqualTo("DRAFT");
        assertThat(doc.get("docNo").asText()).startsWith("OPN/");
        assertThat(doc.get("actions").get("submit").asBoolean()).isTrue();

        JsonNode posted = action(owner.cookie(), owner, owner.storeId(), doc, "submit");
        assertThat(posted.get("status").asText()).isEqualTo("POSTED");

        UUID b1 = batchId(owner.storeId(), p, "B1");
        assertThat(batchQty(b1)).isEqualByComparingTo("10");
        assertThat(balanceQty(owner.storeId(), p)).isEqualByComparingTo("15");
        assertThat(movementSum(owner.storeId(), p)).isEqualByComparingTo("15");
        // weighted average (10 x 30 + 5 x 36) / 15 = 32
        assertThat(jdbc.queryForObject("SELECT avg_cost FROM stock_balances WHERE store_id = ? AND product_id = ?",
                java.math.BigDecimal.class, owner.storeId(), p)).isEqualByComparingTo("32");

        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock?q=dolo")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].quantity", is(15.0)))
                .andExpect(jsonPath("$.data.items[0].batchCount", is(2)))
                .andExpect(jsonPath("$.data.items[0].value", is(480.0)));
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/products/" + p + "/batches")
                .andExpect(jsonPath("$.data.length()", is(2)))
                .andExpect(jsonPath("$.data[0].batchNo", is("B1")))
                .andExpect(jsonPath("$.data[0].sourceType", is("OPENING")));
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/ledger?productId=" + p)
                .andExpect(jsonPath("$.data.totalItems", is(2)))
                .andExpect(jsonPath("$.data.items[0].movementType", is("OPENING")))
                .andExpect(jsonPath("$.data.items[0].referenceNo", startsWith("OPN/")))
                .andExpect(jsonPath("$.data.items[0].productBalanceAfter", is(15.0)));

        // A posted document can't be changed or posted again.
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS + "/" + doc.get("id").asText() + "/submit",
                Map.of("version", posted.get("version").asLong()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("INVALID_STATUS")));
    }

    @Test
    void openingStockRulesAreEnforced() throws Exception {
        Owner owner = registerOwner("Opening Rules Pharma");
        UUID p = product(owner, "Crocin");

        // Expired batch
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS, doc("OPENING", List.of(
                newBatch(p, "OLD", LocalDate.now().minusDays(1), 5, 30))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("BATCH_EXPIRED")))
                .andExpect(jsonPath("$.error.fieldErrors[0].field", is("lines.0.expiryDate")));

        // Selling price above MRP
        Map<String, Object> line = newBatch(p, "X1", LocalDate.now().plusYears(1), 5, 30);
        line.put("sellingPrice", 60);
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS, doc("OPENING", List.of(line)))
                .andExpect(jsonPath("$.error.code", is("PRICE_RULE")));

        // Fractional packs of a product that isn't sold loose
        Map<String, Object> body = productRequest(owner, "Whole Packs Only");
        body.put("allowLooseSale", false);
        UUID whole = UUID.fromString(createProduct(owner, body).get("id").asText());
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS, doc("OPENING", List.of(
                newBatch(whole, "W1", LocalDate.now().plusYears(1), 2.5, 30))))
                .andExpect(jsonPath("$.error.code", is("QUANTITY_NOT_WHOLE")));

        // A store context is required for documents.
        postAs(owner.cookie(), owner.orgId(), null, DOCS, doc("OPENING", List.of(
                newBatch(p, "X2", LocalDate.now().plusYears(1), 5, 30))))
                .andExpect(jsonPath("$.error.code", is("STORE_REQUIRED")));

        // The same batch number again with a different expiry is refused when posted.
        LocalDate expiry = LocalDate.now().plusYears(1);
        openingStock(owner, owner.storeId(), p, "C1", expiry, 5, 30);
        JsonNode again = createDoc(owner.cookie(), owner, owner.storeId(),
                doc("OPENING", List.of(newBatch(p, "c1", expiry.plusMonths(1), 5, 30))));
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS + "/" + again.get("id").asText() + "/submit",
                Map.of("version", again.get("version").asLong()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("BATCH_MISMATCH")));
        // ...and with the same details it adds to the batch.
        openingStock(owner, owner.storeId(), p, "C1", expiry, 3, 30);
        assertThat(batchQty(batchId(owner.storeId(), p, "C1"))).isEqualByComparingTo("8");
        assertThat(jdbc.queryForObject("SELECT quantity_received FROM stock_batches WHERE id = ?",
                java.math.BigDecimal.class, batchId(owner.storeId(), p, "C1"))).isEqualByComparingTo("8");
    }

    @Test
    void draftsCanBeEditedAndCancelled() throws Exception {
        Owner owner = registerOwner("Draft Pharma");
        UUID p = product(owner, "Pan 40");
        JsonNode doc = createDoc(owner.cookie(), owner, owner.storeId(),
                doc("OPENING", List.of(newBatch(p, "D1", LocalDate.now().plusYears(1), 5, 30))));

        Map<String, Object> body = doc("OPENING", List.of(newBatch(p, "D1", LocalDate.now().plusYears(1), 7, 30),
                newBatch(p, "D2", LocalDate.now().plusYears(2), 1, 30)));
        body.put("version", doc.get("version").asLong());
        JsonNode updated = dataOf(putAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS + "/" + doc.get("id").asText(),
                body).andExpect(status().isOk()));
        assertThat(updated.get("lines").size()).isEqualTo(2);

        // A stale version is refused.
        putAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS + "/" + doc.get("id").asText(), body)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("CONCURRENT_MODIFICATION")));

        JsonNode cancelled = action(owner.cookie(), owner, owner.storeId(), updated, "cancel");
        assertThat(cancelled.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(balanceQty(owner.storeId(), p)).isEqualByComparingTo("0");

        getAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS + "?type=OPENING&status=CANCELLED")
                .andExpect(jsonPath("$.data.totalItems", is(1)))
                .andExpect(jsonPath("$.data.items[0].lineCount", is(2)));
    }
}
