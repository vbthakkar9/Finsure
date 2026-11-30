package com.finsure.pharmacy;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.Map;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Pharmacy master data follows module enablement, subscription read-only mode and authentication. */
class PharmacyAccessIT extends PharmacyTestSupport {

    @Test
    void disablingThePharmacyModuleRemovesAccessAndKeepsTheData() throws Exception {
        Owner owner = registerOwner("Module Off Pharma");
        createProduct(owner, productRequest(owner, "Kept Product"));

        mvc.perform(put("/api/v1/organizations/" + owner.orgId() + "/modules/PHARMACY").cookie(owner.cookie())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("enabled", false))))
                .andExpect(status().isOk());
        doGet(owner, "/api/v1/products").andExpect(status().isForbidden());
        doGet(owner, "/api/v1/customers").andExpect(status().isForbidden());
        doGet(owner, "/api/v1/units").andExpect(status().isForbidden());

        mvc.perform(put("/api/v1/organizations/" + owner.orgId() + "/modules/PHARMACY").cookie(owner.cookie())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("enabled", true))))
                .andExpect(status().isOk());
        doGet(owner, "/api/v1/products").andExpect(status().isOk()).andExpect(jsonPath("$.data.totalItems", is(1)));
    }

    @Test
    void afterTheSubscriptionEndsMasterDataIsReadOnly() throws Exception {
        Owner owner = registerOwner("Read Only Pharma");
        createProduct(owner, productRequest(owner, "Readable Product"));
        endSubscription(owner.orgId());

        doGet(owner, "/api/v1/products").andExpect(status().isOk()).andExpect(jsonPath("$.data.totalItems", is(1)));
        doGet(owner, "/api/v1/tax-categories").andExpect(status().isOk());
        doPost(owner, "/api/v1/products", productRequest(owner, "New Product"))
                .andExpect(jsonPath("$.error.code", is("SUBSCRIPTION_ENDED")));
        doPost(owner, "/api/v1/customers", Map.of("name", "New Customer"))
                .andExpect(jsonPath("$.error.code", is("SUBSCRIPTION_ENDED")));
    }

    @Test
    void unauthenticatedRequestsAreRejected() throws Exception {
        mvc.perform(get("/api/v1/products")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/suppliers")).andExpect(status().isUnauthorized());
    }
}
