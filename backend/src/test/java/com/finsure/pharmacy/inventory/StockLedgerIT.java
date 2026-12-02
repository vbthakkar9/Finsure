package com.finsure.pharmacy.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class StockLedgerIT extends InventoryTestSupport {

    @Test
    void movementsAreAppendOnly() throws Exception {
        Owner owner = registerOwner("Ledger Pharma");
        UUID p = product(owner, "Ledger Product");
        openingStock(owner, owner.storeId(), p, "L1", LocalDate.now().plusYears(1), 5, 10);

        assertThatThrownBy(() -> jdbc.update("UPDATE stock_movements SET quantity = 100 WHERE product_id = ?", p))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM stock_movements WHERE product_id = ?", p))
                .hasMessageContaining("append-only");
        // A document line can't be posted twice.
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO stock_movements (tenant_id, organization_id, store_id, product_id, batch_id, movement_type,
                    quantity, unit_cost, value, batch_balance_after, product_balance_after, reference_type, reference_id,
                    reference_line_id)
                SELECT tenant_id, organization_id, store_id, product_id, batch_id, movement_type, quantity, unit_cost,
                       value, batch_balance_after, product_balance_after, reference_type, reference_id, reference_line_id
                FROM stock_movements WHERE product_id = ?""", p))
                .hasMessageContaining("uq_stock_movements_reference");
    }

    @Test
    void concurrentWriteOffsCantOversell() throws Exception {
        Owner owner = registerOwner("Concurrent Pharma");
        setConfig(owner, "ORGANIZATION", owner.orgId(), "inventory.adjustment_requires_approval", false);
        UUID p = product(owner, "Concurrent Product");
        UUID batch = openingStock(owner, owner.storeId(), p, "K1", LocalDate.now().plusYears(1), 10, 10);

        int n = 4;
        List<JsonNode> docs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            docs.add(createDoc(owner.cookie(), owner, owner.storeId(),
                    doc("WRITE_OFF", List.of(batchLine(p, batch, 4, "DAMAGED")))));
        }
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (JsonNode d : docs) {
                Callable<Integer> call = () -> {
                    start.await();
                    MvcResult r = mvc.perform(withContext(post(DOCS + "/" + d.get("id").asText() + "/submit"),
                                    owner.cookie(), owner.orgId(), owner.storeId())
                                    .contentType("application/json")
                                    .content(json.writeValueAsString(Map.of("version", d.get("version").asLong()))))
                            .andReturn();
                    return r.getResponse().getStatus();
                };
                results.add(pool.submit(call));
            }
            start.countDown();
            int ok = 0;
            for (Future<Integer> f : results) {
                if (f.get() == 200) {
                    ok++;
                }
            }
            assertThat(ok).isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
        assertThat(batchQty(batch)).isEqualByComparingTo("2");
        assertThat(balanceQty(owner.storeId(), p)).isEqualByComparingTo(movementSum(owner.storeId(), p));
    }
}
