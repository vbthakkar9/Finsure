package com.finsure.pharmacy.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Tenant isolation, store authorization, role limits and read-only mode for inventory. */
class InventoryAccessIT extends InventoryTestSupport {

    @Test
    void otherTenantsCantSeeOrTouchStock() throws Exception {
        Owner a = registerOwner("Isolation A Pharma");
        Owner b = registerOwner("Isolation B Pharma");
        UUID p = product(a, "Isolated Product");
        UUID batch = openingStock(a, a.storeId(), p, "I1", LocalDate.now().plusYears(1), 5, 10);
        JsonNode doc = createDoc(a.cookie(), a, a.storeId(), doc("WRITE_OFF", List.of(batchLine(p, batch, 1, "DAMAGED"))));

        getAs(b.cookie(), b.orgId(), b.storeId(), DOCS + "/" + doc.get("id").asText())
                .andExpect(status().isNotFound());
        getAs(b.cookie(), b.orgId(), null, "/api/v1/stock").andExpect(jsonPath("$.data.totalItems", is(0)));
        getAs(b.cookie(), b.orgId(), b.storeId(), "/api/v1/stock/products/" + p + "/batches")
                .andExpect(status().isNotFound());
        // Another tenant's batch can't be used in a document.
        postAs(b.cookie(), b.orgId(), b.storeId(), DOCS, doc("WRITE_OFF", List.of(batchLine(p, batch, 1, "DAMAGED"))))
                .andExpect(status().isBadRequest());
        // Nor reached with A's headers.
        getAs(b.cookie(), a.orgId(), a.storeId(), "/api/v1/stock").andExpect(status().isForbidden());
    }

    @Test
    void rolesLimitWhatUsersCanDo() throws Exception {
        Owner owner = registerOwner("Roles Inventory Pharma");
        UUID second = createStore(owner, "Roles Inventory Surat");
        UUID p = product(owner, "Role Product");
        UUID batch = openingStock(owner, owner.storeId(), p, "RL1", LocalDate.now().plusYears(1), 5, 10);
        openingStock(owner, second, p, "RL2", LocalDate.now().plusYears(1), 7, 10);

        Cookie billing = storeMemberWithRole(owner, owner.storeId(), "BILLING_OPERATOR", "bill");
        getAs(billing, owner.orgId(), owner.storeId(), "/api/v1/stock")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].value").doesNotExist());
        postAs(billing, owner.orgId(), owner.storeId(), DOCS, doc("WRITE_OFF", List.of(batchLine(p, batch, 1, "DAMAGED"))))
                .andExpect(status().isForbidden());
        getAs(billing, owner.orgId(), owner.storeId(), "/api/v1/stock/valuation").andExpect(status().isForbidden());
        // Only their own store
        getAs(billing, owner.orgId(), second, "/api/v1/stock").andExpect(status().isForbidden());
        getAs(billing, owner.orgId(), null, "/api/v1/stock").andExpect(jsonPath("$.data.totalItems", is(1)));

        // The owner sees both stores at organization level.
        getAs(owner.cookie(), owner.orgId(), null, "/api/v1/stock").andExpect(jsonPath("$.data.totalItems", is(2)));
        getAs(owner.cookie(), owner.orgId(), null, "/api/v1/stock?storeId=" + second)
                .andExpect(jsonPath("$.data.items[0].quantity", is(7.0)));

        Cookie accountant = orgMemberWithRole(owner, "ACCOUNTANT", "acct");
        getAs(accountant, owner.orgId(), null, "/api/v1/stock/valuation")
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totals.quantity", is(12.0)));
        postAs(accountant, owner.orgId(), owner.storeId(), DOCS, doc("WRITE_OFF", List.of(batchLine(p, batch, 1, "DAMAGED"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void afterTheSubscriptionEndsStockIsReadOnly() throws Exception {
        Owner owner = registerOwner("Read Only Inventory Pharma");
        UUID p = product(owner, "Read Only Product");
        UUID batch = openingStock(owner, owner.storeId(), p, "RO1", LocalDate.now().plusYears(1), 5, 10);
        endSubscription(owner.orgId());

        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock").andExpect(status().isOk());
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/ledger").andExpect(status().isOk());
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), DOCS,
                doc("WRITE_OFF", List.of(batchLine(p, batch, 1, "DAMAGED"))))
                .andExpect(jsonPath("$.error.code", is("SUBSCRIPTION_ENDED")));
    }

    @Test
    void unauthenticatedRequestsAreRejected() throws Exception {
        mvc.perform(get("/api/v1/stock")).andExpect(status().isUnauthorized());
        mvc.perform(get(DOCS)).andExpect(status().isUnauthorized());
        postAs(null, null, null, DOCS, Map.of("docType", "COUNT")).andExpect(status().isUnauthorized());
    }
}
