package com.finsure.pharmacy;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Mandatory scenarios 7 and 8: the product master is shared by all stores, and each store can
 * have its own price and availability.
 */
class StoreProductPricingIT extends PharmacyTestSupport {

    private static Map<String, Object> setting(Object price, boolean active, Long version) {
        Map<String, Object> body = new HashMap<>();
        body.put("sellingPrice", price);
        body.put("active", active);
        body.put("minStock", 5);
        body.put("reorderLevel", 10);
        body.put("reorderQuantity", 20);
        body.put("shelfLocation", "A-3");
        body.put("version", version);
        return body;
    }

    @Test
    void sharedProductHasStoreSpecificPricesAndAvailability() throws Exception {
        Owner owner = registerOwner("Chain Pharma");
        UUID second = createStore(owner, "Chain Pharma Surat");
        JsonNode product = createProduct(owner, productRequest(owner, "Ecosprin 75"));
        String id = product.get("id").asText();

        // Both stores see the catalogue product at the catalogue price.
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/products/" + id)
                .andExpect(jsonPath("$.data.store.sellingPrice", is(45.0)))
                .andExpect(jsonPath("$.data.store.priceOverridden", is(false)));

        JsonNode saved = dataOf(putAs(owner.cookie(), owner.orgId(), null,
                "/api/v1/products/" + id + "/store-settings/" + second, setting(42.50, true, null))
                .andExpect(status().isOk()));
        assertThat(saved.get("overridden").asBoolean()).isTrue();
        assertThat(saved.get("effectivePrice").decimalValue()).isEqualByComparingTo("42.50");

        getAs(owner.cookie(), owner.orgId(), second, "/api/v1/products?q=ecosprin")
                .andExpect(jsonPath("$.data.items[0].price", is(42.5)))
                .andExpect(jsonPath("$.data.items[0].priceOverridden", is(true)));
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/products?q=ecosprin")
                .andExpect(jsonPath("$.data.items[0].price", is(45.0)))
                .andExpect(jsonPath("$.data.items[0].priceOverridden", is(false)));

        // Stop selling it in the second store only.
        putAs(owner.cookie(), owner.orgId(), null, "/api/v1/products/" + id + "/store-settings/" + second,
                setting(42.50, false, saved.get("version").asLong())).andExpect(status().isOk());
        getAs(owner.cookie(), owner.orgId(), second, "/api/v1/products/" + id)
                .andExpect(jsonPath("$.data.store.activeInStore", is(false)))
                .andExpect(jsonPath("$.data.store.sellable", is(false)));
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/products/" + id)
                .andExpect(jsonPath("$.data.store.sellable", is(true)));

        // The product page lists both stores.
        JsonNode list = dataOf(doGet(owner, "/api/v1/products/" + id + "/store-settings"));
        assertThat(list).hasSize(2);
        list.forEach(row -> assertThat(row.get("canManage").asBoolean()).isTrue());

        // Reset brings back the catalogue values.
        deleteAs(owner.cookie(), owner.orgId(), null, "/api/v1/products/" + id + "/store-settings/" + second)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.overridden", is(false)))
                .andExpect(jsonPath("$.data.effectivePrice", is(45.0)));
        doGet(owner, "/api/v1/products/" + id + "/history")
                .andExpect(jsonPath("$.data.items[0].action", is("STORE_PRODUCT_RESET")))
                .andExpect(jsonPath("$.data.items[0].storeName", is("Chain Pharma Surat")));
    }

    @Test
    void storePricesStayWithinTheMrp() throws Exception {
        Owner owner = registerOwner("Mrp Pharma");
        JsonNode product = createProduct(owner, productRequest(owner, "Telma 40"));
        String id = product.get("id").asText();

        putAs(owner.cookie(), owner.orgId(), null, "/api/v1/products/" + id + "/store-settings/" + owner.storeId(),
                setting(51.00, true, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("PRICE_RULE")));
        putAs(owner.cookie(), owner.orgId(), null, "/api/v1/products/" + id + "/store-settings/" + owner.storeId(),
                setting(49.00, true, null)).andExpect(status().isOk());

        // Lowering the MRP below a store's price is refused.
        updateProduct(owner, product, Map.of("mrp", 48.00, "sellingPrice", 45.00))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("MRP_BELOW_STORE_PRICE")));
        // A second first-save (stale null version) is a conflict, not a duplicate row.
        putAs(owner.cookie(), owner.orgId(), null, "/api/v1/products/" + id + "/store-settings/" + owner.storeId(),
                setting(40.00, true, null))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("CONCURRENT_MODIFICATION")));
    }

    @Test
    void storeRolesManagePricesOnlyWhereAllowed() throws Exception {
        Owner owner = registerOwner("Roles Price Pharma");
        UUID second = createStore(owner, "Roles Price Pharma Two");
        String id = createProduct(owner, productRequest(owner, "Pantocid 40")).get("id").asText();

        Cookie manager = storeMemberWithRole(owner, owner.storeId(), "STORE_MANAGER", "price-manager");
        putAs(manager, owner.orgId(), owner.storeId(), "/api/v1/products/" + id + "/store-settings/" + owner.storeId(),
                setting(44.00, true, null)).andExpect(status().isOk());
        putAs(manager, owner.orgId(), owner.storeId(), "/api/v1/products/" + id + "/store-settings/" + second,
                setting(44.00, true, null)).andExpect(status().isForbidden());
        // The manager sees only their own store on the product page, and cannot edit the catalogue.
        JsonNode list = dataOf(getAs(manager, owner.orgId(), owner.storeId(), "/api/v1/products/" + id + "/store-settings"));
        assertThat(list).hasSize(1);
        assertThat(list.get(0).get("storeId").asText()).isEqualTo(owner.storeId().toString());
        postAs(manager, owner.orgId(), owner.storeId(), "/api/v1/products", productRequest(owner, "Manager Product"))
                .andExpect(status().isForbidden());

        Cookie operator = storeMemberWithRole(owner, owner.storeId(), "BILLING_OPERATOR", "price-operator");
        getAs(operator, owner.orgId(), owner.storeId(), "/api/v1/products/" + id)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.store.sellingPrice", is(44.0)));
        putAs(operator, owner.orgId(), owner.storeId(), "/api/v1/products/" + id + "/store-settings/" + owner.storeId(),
                setting(43.00, true, 0L)).andExpect(status().isForbidden());
        JsonNode operatorView = dataOf(getAs(operator, owner.orgId(), owner.storeId(),
                "/api/v1/products/" + id + "/store-settings"));
        assertThat(operatorView.get(0).get("canManage").asBoolean()).isFalse();
        // A billing operator cannot open a store they are not assigned to.
        getAs(operator, owner.orgId(), second, "/api/v1/products").andExpect(status().isForbidden());
    }
}
