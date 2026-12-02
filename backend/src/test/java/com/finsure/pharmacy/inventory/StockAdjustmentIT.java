package com.finsure.pharmacy.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Adjustments and write-offs, with and without approval. */
class StockAdjustmentIT extends InventoryTestSupport {

    @Test
    void adjustmentWaitsForApprovalByAnotherUser() throws Exception {
        Owner owner = registerOwner("Approval Pharma");
        UUID p = product(owner, "Azithral 500");
        UUID batch = openingStock(owner, owner.storeId(), p, "A1", LocalDate.now().plusYears(1), 10, 40);
        Cookie manager = storeMemberWithRole(owner, owner.storeId(), "STORE_MANAGER", "mgr");

        JsonNode doc = createDoc(manager, owner, owner.storeId(), doc("ADJUSTMENT",
                List.of(batchLine(p, batch, -3, "LOST"))));
        assertThat(doc.get("actions").get("needsApproval").asBoolean()).isTrue();
        JsonNode pending = action(manager, owner, owner.storeId(), doc, "submit");
        assertThat(pending.get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(batchQty(batch)).isEqualByComparingTo("10");

        // The creator can't approve their own adjustment.
        assertThat(pending.get("actions").get("approve").asBoolean()).isFalse();
        postAs(manager, owner.orgId(), owner.storeId(), DOCS + "/" + doc.get("id").asText() + "/approve",
                Map.of("version", pending.get("version").asLong()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code", is("SELF_APPROVAL_NOT_ALLOWED")));

        JsonNode posted = action(owner.cookie(), owner, owner.storeId(), pending, "approve");
        assertThat(posted.get("status").asText()).isEqualTo("POSTED");
        assertThat(posted.get("approvedByName").asText()).startsWith("Owner of");
        assertThat(batchQty(batch)).isEqualByComparingTo("7");
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/ledger?batchId=" + batch)
                .andExpect(jsonPath("$.data.items[0].movementType", is("ADJUSTMENT_OUT")))
                .andExpect(jsonPath("$.data.items[0].quantity", is(-3.0)))
                .andExpect(jsonPath("$.data.items[0].reason", is("LOST: ADJUSTMENT test")));
    }

    @Test
    void selfApprovalAndNoApprovalSettings() throws Exception {
        Owner owner = registerOwner("Self Approval Pharma");
        UUID p = product(owner, "Shelcal");
        UUID batch = openingStock(owner, owner.storeId(), p, "S1", LocalDate.now().plusYears(1), 10, 40);

        setConfig(owner, "STORE", owner.storeId(), "inventory.allow_self_approval", true);
        JsonNode pending = action(owner.cookie(), owner, owner.storeId(),
                createDoc(owner.cookie(), owner, owner.storeId(), doc("ADJUSTMENT", List.of(batchLine(p, batch, 2, "FOUND")))),
                "submit");
        assertThat(pending.get("actions").get("approve").asBoolean()).isTrue();
        action(owner.cookie(), owner, owner.storeId(), pending, "approve");
        assertThat(batchQty(batch)).isEqualByComparingTo("12");

        setConfig(owner, "STORE", owner.storeId(), "inventory.adjustment_requires_approval", false);
        JsonNode posted = action(owner.cookie(), owner, owner.storeId(),
                createDoc(owner.cookie(), owner, owner.storeId(), doc("WRITE_OFF", List.of(batchLine(p, batch, 4, "DAMAGED")))),
                "submit");
        assertThat(posted.get("status").asText()).isEqualTo("POSTED");
        assertThat(batchQty(batch)).isEqualByComparingTo("8");
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/ledger?batchId=" + batch)
                .andExpect(jsonPath("$.data.items[0].movementType", is("DAMAGE_WRITE_OFF")))
                .andExpect(jsonPath("$.data.items[1].movementType", is("ADJUSTMENT_IN")));
    }

    @Test
    void writeOffOfAnExpiredBatchIsAnExpiryWriteOff() throws Exception {
        Owner owner = registerOwner("Expired Write Off Pharma");
        setConfig(owner, "ORGANIZATION", owner.orgId(), "inventory.adjustment_requires_approval", false);
        UUID p = product(owner, "Expired Syrup");
        UUID batch = openingStock(owner, owner.storeId(), p, "E1", LocalDate.now().plusYears(1), 6, 20);
        jdbc.update("UPDATE stock_batches SET expiry_date = ?, mfg_date = NULL WHERE id = ?",
                LocalDate.now().minusDays(3), batch);

        action(owner.cookie(), owner, owner.storeId(),
                createDoc(owner.cookie(), owner, owner.storeId(), doc("WRITE_OFF", List.of(batchLine(p, batch, 6, "EXPIRED")))),
                "submit");
        assertThat(batchQty(batch)).isEqualByComparingTo("0");
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/ledger?batchId=" + batch)
                .andExpect(jsonPath("$.data.items[0].movementType", is("EXPIRY_WRITE_OFF")));
    }

    @Test
    void stockCantGoNegativeAndRejectionKeepsStock() throws Exception {
        Owner owner = registerOwner("Negative Pharma");
        UUID p = product(owner, "Limcee");
        UUID batch = openingStock(owner, owner.storeId(), p, "N1", LocalDate.now().plusYears(1), 5, 10);

        postAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS,
                doc("WRITE_OFF", List.of(batchLine(p, batch, 6, "DAMAGED"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code", is("INSUFFICIENT_STOCK")))
                .andExpect(jsonPath("$.error.fieldErrors[0].field", is("lines.0.quantity")));
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS,
                doc("WRITE_OFF", List.of(batchLine(p, batch, 3, null))))
                .andExpect(jsonPath("$.error.code", is("REASON_REQUIRED")));

        // Two pending write-offs of 4 each: the second one fails at approval.
        Cookie manager = storeMemberWithRole(owner, owner.storeId(), "STORE_MANAGER", "neg");
        JsonNode first = action(manager, owner, owner.storeId(),
                createDoc(manager, owner, owner.storeId(), doc("WRITE_OFF", List.of(batchLine(p, batch, 4, "DAMAGED")))),
                "submit");
        JsonNode second = action(manager, owner, owner.storeId(),
                createDoc(manager, owner, owner.storeId(), doc("WRITE_OFF", List.of(batchLine(p, batch, 4, "DAMAGED")))),
                "submit");
        action(owner.cookie(), owner, owner.storeId(), first, "approve");
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS + "/" + second.get("id").asText() + "/approve",
                Map.of("version", second.get("version").asLong()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("INSUFFICIENT_STOCK")));
        assertThat(batchQty(batch)).isEqualByComparingTo("1");

        JsonNode rejected = dataOf(postAs(owner.cookie(), owner.orgId(), owner.storeId(),
                DOCS + "/" + second.get("id").asText() + "/reject",
                Map.of("version", second.get("version").asLong(), "reason", "Not enough stock"))
                .andExpect(status().isOk()));
        assertThat(rejected.get("status").asText()).isEqualTo("REJECTED");
        assertThat(rejected.get("rejectionReason").asText()).isEqualTo("Not enough stock");
        assertThat(batchQty(batch)).isEqualByComparingTo("1");
    }
}
