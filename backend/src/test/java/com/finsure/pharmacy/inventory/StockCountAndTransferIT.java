package com.finsure.pharmacy.inventory;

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

class StockCountAndTransferIT extends InventoryTestSupport {

    @Test
    void stockCountPostsDifferencesAgainstTheCurrentQuantity() throws Exception {
        Owner owner = registerOwner("Count Pharma");
        setConfig(owner, "ORGANIZATION", owner.orgId(), "inventory.adjustment_requires_approval", false);
        UUID p = product(owner, "Count Product");
        UUID a = openingStock(owner, owner.storeId(), p, "CA", LocalDate.now().plusYears(1), 10, 20);
        UUID b = openingStock(owner, owner.storeId(), p, "CB", LocalDate.now().plusYears(2), 4, 20);

        JsonNode count = createDoc(owner.cookie(), owner, owner.storeId(), Map.of("docType", "COUNT"));
        assertThat(count.get("lines").size()).isEqualTo(2);
        assertThat(count.get("lines").get(0).get("systemQuantity").decimalValue()).isEqualByComparingTo("10");

        // Nothing counted yet
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS + "/" + count.get("id").asText() + "/submit",
                Map.of("version", count.get("version").asLong()))
                .andExpect(jsonPath("$.error.code", is("NOTHING_COUNTED")));

        Map<String, Object> entries = new HashMap<>();
        entries.put("version", count.get("version").asLong());
        entries.put("lines", List.of(
                Map.of("lineId", count.get("lines").get(0).get("id").asText(), "countedQuantity", 8),
                Map.of("lineId", count.get("lines").get(1).get("id").asText(), "countedQuantity", 5)));
        JsonNode counted = dataOf(putAs(owner.cookie(), owner.orgId(), owner.storeId(),
                DOCS + "/" + count.get("id").asText() + "/counts", entries).andExpect(status().isOk()));

        // Stock moves while counting: one more pack of CA is written off.
        action(owner.cookie(), owner, owner.storeId(),
                createDoc(owner.cookie(), owner, owner.storeId(), doc("WRITE_OFF", List.of(batchLine(p, a, 1, "DAMAGED")))),
                "submit");

        action(owner.cookie(), owner, owner.storeId(), counted, "submit");
        assertThat(batchQty(a)).isEqualByComparingTo("8");
        assertThat(batchQty(b)).isEqualByComparingTo("5");
        assertThat(balanceQty(owner.storeId(), p)).isEqualByComparingTo("13");
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/ledger?referenceId=" + count.get("id").asText())
                .andExpect(jsonPath("$.data.totalItems", is(2)))
                .andExpect(jsonPath("$.data.items[0].movementType", is("COUNT_GAIN")))
                .andExpect(jsonPath("$.data.items[1].movementType", is("COUNT_LOSS")))
                .andExpect(jsonPath("$.data.items[1].quantity", is(-1.0)));
    }

    @Test
    void transferMovesTheBatchToAnotherStore() throws Exception {
        Owner owner = registerOwner("Transfer Pharma");
        UUID second = createStore(owner, "Transfer Pharma Surat");
        UUID p = product(owner, "Transfer Product");
        LocalDate expiry = LocalDate.now().plusYears(1);
        UUID batch = openingStock(owner, owner.storeId(), p, "T1", expiry, 10, 25);

        Map<String, Object> body = doc("TRANSFER", List.of(batchLine(p, batch, 4, null)));
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS, body)
                .andExpect(jsonPath("$.error.code", is("TARGET_REQUIRED")));
        body.put("targetStoreId", owner.storeId());
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS, body)
                .andExpect(jsonPath("$.error.code", is("SAME_STORE")));
        Owner other = registerOwner("Other Transfer Pharma");
        body.put("targetStoreId", other.storeId());
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS, body)
                .andExpect(jsonPath("$.error.code", is("INVALID_REFERENCE")));

        body.put("targetStoreId", second);
        JsonNode posted = action(owner.cookie(), owner, owner.storeId(),
                createDoc(owner.cookie(), owner, owner.storeId(), body), "submit");
        assertThat(posted.get("status").asText()).isEqualTo("POSTED");

        assertThat(batchQty(batch)).isEqualByComparingTo("6");
        UUID target = batchId(second, p, "T1");
        assertThat(batchQty(target)).isEqualByComparingTo("4");
        Map<String, Object> copied = jdbc.queryForMap("SELECT expiry_date, cost_price, mrp FROM stock_batches WHERE id = ?", target);
        assertThat(copied.get("expiry_date").toString()).isEqualTo(expiry.toString());
        assertThat((java.math.BigDecimal) copied.get("cost_price")).isEqualByComparingTo("25");
        // valuation is unchanged by the transfer
        assertThat(balanceQty(owner.storeId(), p).add(balanceQty(second, p))).isEqualByComparingTo("10");

        // The receiving store sees the transfer too.
        getAs(owner.cookie(), owner.orgId(), second, DOCS + "?type=TRANSFER")
                .andExpect(jsonPath("$.data.totalItems", is(1)));
        getAs(owner.cookie(), owner.orgId(), second, "/api/v1/stock/ledger?productId=" + p)
                .andExpect(jsonPath("$.data.items[0].movementType", is("TRANSFER_IN")));

        // Expired batches can't be transferred.
        jdbc.update("UPDATE stock_batches SET expiry_date = ?, mfg_date = NULL WHERE id = ?",
                LocalDate.now().minusDays(1), batch);
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS, body)
                .andExpect(jsonPath("$.error.code", is("BATCH_EXPIRED")));
    }
}
