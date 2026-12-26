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

class InventoryReportsIT extends InventoryTestSupport {

    @Test
    void expiryBucketsAndSupplierFilter() throws Exception {
        Owner owner = registerOwner("Expiry Pharma");
        UUID p = product(owner, "Expiry Product");
        LocalDate today = LocalDate.now();
        openingStock(owner, owner.storeId(), p, "E20", today.plusDays(20), 2, 10);
        openingStock(owner, owner.storeId(), p, "E50", today.plusDays(50), 3, 10);
        openingStock(owner, owner.storeId(), p, "E80", today.plusDays(80), 4, 10);
        openingStock(owner, owner.storeId(), p, "E200", today.plusDays(200), 5, 10);
        UUID old = openingStock(owner, owner.storeId(), p, "EOLD", today.plusDays(10), 6, 10);
        jdbc.update("UPDATE stock_batches SET expiry_date = ?, mfg_date = NULL WHERE id = ?", today.minusDays(5), old);

        JsonNode report = dataOf(getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/expiry?bucket=D60")
                .andExpect(status().isOk()));
        assertThat(report.get("alertDays").asInt()).isEqualTo(90);
        Map<String, Integer> counts = new HashMap<>();
        report.get("buckets").forEach(b -> counts.put(b.get("bucket").asText(), b.get("batches").asInt()));
        assertThat(counts).containsEntry("EXPIRED", 1).containsEntry("D30", 1).containsEntry("D60", 2)
                .containsEntry("D90", 3).containsEntry("ALERT", 3);
        assertThat(report.get("items").get("totalItems").asInt()).isEqualTo(2);
        assertThat(report.get("items").get("items").get(0).get("batchNo").asText()).isEqualTo("E20");
        assertThat(report.get("items").get("items").get(0).get("expiryStatus").asText()).isEqualTo("NEAR");

        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/expiry?bucket=EXPIRED")
                .andExpect(jsonPath("$.data.items.items[0].batchNo", is("EOLD")))
                .andExpect(jsonPath("$.data.items.items[0].expiryStatus", is("EXPIRED")));

        // Stock list: the expired quantity isn't saleable.
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock?filter=EXPIRED")
                .andExpect(jsonPath("$.data.totalItems", is(1)))
                .andExpect(jsonPath("$.data.items[0].quantity", is(20.0)))
                .andExpect(jsonPath("$.data.items[0].saleableQuantity", is(14.0)))
                .andExpect(jsonPath("$.data.items[0].expiredQuantity", is(6.0)));

        // Supplier filter
        UUID supplier = UUID.fromString(dataOf(doPost(owner, "/api/v1/suppliers", Map.of("name", "Expiry Distributors",
                        "gstin", gstin("24", randomPan())))
                .andExpect(status().isCreated())).get("id").asText());
        Map<String, Object> line = newBatch(p, "SUP1", today.plusDays(15), 1, 10);
        line.put("supplierId", supplier);
        action(owner.cookie(), owner, owner.storeId(),
                createDoc(owner.cookie(), owner, owner.storeId(), doc("OPENING", List.of(line))), "submit");
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/expiry?bucket=ALERT&supplierId=" + supplier)
                .andExpect(jsonPath("$.data.items.totalItems", is(1)))
                .andExpect(jsonPath("$.data.items.items[0].supplierName", is("Expiry Distributors")));
    }

    @Test
    void reorderSuggestionsFollowStoreLevels() throws Exception {
        Owner owner = registerOwner("Reorder Pharma");
        UUID low = product(owner, "Low Product");
        UUID fine = product(owner, "Fine Product");
        UUID none = product(owner, "Unset Product");
        openingStock(owner, owner.storeId(), low, "R1", LocalDate.now().plusYears(1), 3, 10);
        openingStock(owner, owner.storeId(), fine, "R2", LocalDate.now().plusYears(1), 50, 10);
        openingStock(owner, owner.storeId(), none, "R3", LocalDate.now().plusYears(1), 1, 10);
        for (UUID p : List.of(low, fine)) {
            Map<String, Object> s = new HashMap<>();
            s.put("active", true);
            s.put("minStock", 5);
            s.put("reorderLevel", 10);
            s.put("reorderQuantity", p.equals(low) ? null : 30);
            putAs(owner.cookie(), owner.orgId(), null, "/api/v1/products/" + p + "/store-settings/" + owner.storeId(), s)
                    .andExpect(status().isOk());
        }

        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/reorder")
                .andExpect(jsonPath("$.data.totalItems", is(1)))
                .andExpect(jsonPath("$.data.items[0].productName", is("Low Product")))
                .andExpect(jsonPath("$.data.items[0].belowMinimum", is(true)))
                .andExpect(jsonPath("$.data.items[0].suggestedQuantity", is(8)));
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock?filter=LOW")
                .andExpect(jsonPath("$.data.totalItems", is(1)))
                .andExpect(jsonPath("$.data.items[0].lowStock", is(true)));
    }

    @Test
    void valuationByBatchCostAndWeightedAverage() throws Exception {
        Owner owner = registerOwner("Valuation Pharma");
        setConfig(owner, "ORGANIZATION", owner.orgId(), "inventory.adjustment_requires_approval", false);
        UUID p = product(owner, "Valued Product");
        UUID cheap = openingStock(owner, owner.storeId(), p, "V1", LocalDate.now().plusYears(1), 10, 20);
        openingStock(owner, owner.storeId(), p, "V2", LocalDate.now().plusYears(2), 10, 30);
        // avg cost 25; write off 5 of the cheap batch: FIFO 5x20 + 10x30 = 400, weighted average 15 x 25 = 375
        action(owner.cookie(), owner, owner.storeId(),
                createDoc(owner.cookie(), owner, owner.storeId(), doc("WRITE_OFF", List.of(batchLine(p, cheap, 5, "DAMAGED")))),
                "submit");

        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/valuation")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.method", is("FIFO")))
                .andExpect(jsonPath("$.data.totals.quantity", is(15.0)))
                .andExpect(jsonPath("$.data.totals.fifoValue", is(400.0)))
                .andExpect(jsonPath("$.data.totals.weightedAverageValue", is(375.0)))
                .andExpect(jsonPath("$.data.items.items[0].avgCost", is(25.0)));

        setConfig(owner, "ORGANIZATION", owner.orgId(), "inventory.valuation_method", "WEIGHTED_AVERAGE");
        getAs(owner.cookie(), owner.orgId(), null, "/api/v1/stock/valuation")
                .andExpect(jsonPath("$.data.method", is("WEIGHTED_AVERAGE")));
    }
}
