package com.finsure.pharmacy;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The shared product catalogue: codes, pricing and regulatory rules, duplicates, search, history. */
class ProductIT extends PharmacyTestSupport {

    @Test
    void createsProductsWithGeneratedCodesUsingTheConfiguredPrefix() throws Exception {
        Owner owner = registerOwner("Code Pharma");
        JsonNode first = createProduct(owner, productRequest(owner, "Crocin Advance"));
        assertThat(first.get("code").asText()).isEqualTo("PRD00001");
        assertThat(first.get("packUnitCode").asText()).isEqualTo("STRIP");
        assertThat(first.get("baseUnitCode").asText()).isEqualTo("TAB");
        assertThat(first.get("gstRate").decimalValue()).isEqualByComparingTo("5");
        assertThat(first.get("status").asText()).isEqualTo("ACTIVE");

        // The organization changes the prefix; the running number continues.
        doPut(owner, "/api/v1/configurations/ORGANIZATION/" + owner.orgId() + "/product.code_prefix", Map.of("value", "MED"))
                .andExpect(status().isOk());
        JsonNode second = createProduct(owner, productRequest(owner, "Calpol"));
        assertThat(second.get("code").asText()).isEqualTo("MED00002");

        Map<String, Object> manual = productRequest(owner, "Combiflam");
        manual.put("code", "cmb-1");
        assertThat(createProduct(owner, manual).get("code").asText()).isEqualTo("CMB-1");
        Map<String, Object> clash = productRequest(owner, "Combiflam Plus");
        clash.put("code", "CMB-1");
        doPost(owner, "/api/v1/products", clash)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("DUPLICATE_CODE")));
    }

    @Test
    void enforcesPriceScheduleAndHsnRules() throws Exception {
        Owner owner = registerOwner("Rules Pharma");

        Map<String, Object> aboveMrp = productRequest(owner, "Above MRP");
        aboveMrp.put("sellingPrice", 55.00);
        doPost(owner, "/api/v1/products", aboveMrp).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("PRICE_RULE")))
                .andExpect(jsonPath("$.error.fieldErrors[0].field", is("sellingPrice")));
        Map<String, Object> pts = productRequest(owner, "PTS above PTR");
        pts.put("pts", 39.00);
        doPost(owner, "/api/v1/products", pts).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[0].field", is("pts")));

        Map<String, Object> scheduleH = productRequest(owner, "Azithral 500");
        scheduleH.put("schedule", "H");
        scheduleH.put("prescriptionRequired", false);
        assertThat(createProduct(owner, scheduleH).get("prescriptionRequired").asBoolean()).isTrue();

        Map<String, Object> badHsn = productRequest(owner, "Bad HSN");
        badHsn.put("hsnCode", "30049");
        doPost(owner, "/api/v1/products", badHsn).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("VALIDATION_FAILED")));

        // With six HSN digits configured, a four-digit code is refused.
        doPut(owner, "/api/v1/configurations/ORGANIZATION/" + owner.orgId() + "/gst.hsn_min_digits", Map.of("value", "6"))
                .andExpect(status().isOk());
        Map<String, Object> shortHsn = productRequest(owner, "Short HSN");
        shortHsn.put("hsnCode", "3004");
        doPost(owner, "/api/v1/products", shortHsn).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("HSN_TOO_SHORT")));
        shortHsn.put("hsnCode", "300490");
        createProduct(owner, shortHsn);
    }

    @Test
    void detectsDuplicatesAndSuggestsSimilarProducts() throws Exception {
        Owner owner = registerOwner("Duplicate Pharma");
        UUID cipla = createManufacturer(owner, "Cipla");
        Map<String, Object> request = productRequest(owner, "Azee 500");
        request.put("manufacturerId", cipla);
        JsonNode azee = createProduct(owner, request);

        Map<String, Object> same = productRequest(owner, "AZEE 500");
        same.put("manufacturerId", cipla);
        doPost(owner, "/api/v1/products", same).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code", is("DUPLICATE_PRODUCT")));
        // Another pack size is another product.
        same.put("unitsPerPack", 3);
        createProduct(owner, same);

        doGet(owner, "/api/v1/products/similar?name=azee").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()", is(2)));
        doGet(owner, "/api/v1/products/similar?name=azee&excludeId=" + azee.get("id").asText())
                .andExpect(jsonPath("$.data.length()", is(1)));
    }

    @Test
    void searchesByNameGenericNameCodeAndBarcodeWithPaging() throws Exception {
        Owner owner = registerOwner("Search Pharma");
        for (int i = 1; i <= 3; i++) {
            Map<String, Object> request = productRequest(owner, "Pan " + (i * 20));
            request.put("genericName", "Pantoprazole");
            createProduct(owner, request);
        }
        Map<String, Object> withBarcode = productRequest(owner, "Shelcal 500");
        withBarcode.put("genericName", "Calcium carbonate");
        withBarcode.put("barcode", "8901030865275");
        JsonNode shelcal = createProduct(owner, withBarcode);

        doGet(owner, "/api/v1/products?q=pantopra&size=2").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalItems", is(3))).andExpect(jsonPath("$.data.totalPages", is(2)))
                .andExpect(jsonPath("$.data.items.length()", is(2)));
        doGet(owner, "/api/v1/products?q=8901030865275")
                .andExpect(jsonPath("$.data.totalItems", is(1)))
                .andExpect(jsonPath("$.data.items[0].name", is("Shelcal 500")))
                .andExpect(jsonPath("$.data.items[0].primaryBarcode", is("8901030865275")));
        doGet(owner, "/api/v1/products?q=" + shelcal.get("code").asText().toLowerCase())
                .andExpect(jsonPath("$.data.totalItems", is(1)));
        doGet(owner, "/api/v1/products?q=100%25").andExpect(jsonPath("$.data.totalItems", is(0)));
    }

    @Test
    void updatesWithOptimisticLockingAndKeepsHistory() throws Exception {
        Owner owner = registerOwner("History Pharma");
        JsonNode product = createProduct(owner, productRequest(owner, "Montair LC"));

        JsonNode updated = dataOf(updateProduct(owner, product, Map.of("mrp", 60.00, "sellingPrice", 55.00))
                .andExpect(status().isOk()));
        assertThat(updated.get("mrp").decimalValue()).isEqualByComparingTo("60");
        updateProduct(owner, product, Map.of("mrp", 70.00)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code", is("CONCURRENT_MODIFICATION")));

        String id = product.get("id").asText();
        doPost(owner, "/api/v1/products/" + id + "/barcodes/generate", null).andExpect(status().isCreated());
        doGet(owner, "/api/v1/products/" + id + "/history").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalItems", is(3)))
                .andExpect(jsonPath("$.data.items[0].action", is("PRODUCT_BARCODE_ADDED")))
                .andExpect(jsonPath("$.data.items[1].action", is("PRODUCT_UPDATED")))
                .andExpect(jsonPath("$.data.items[1].before.mrp", is(50.0)))
                .andExpect(jsonPath("$.data.items[1].after.mrp", is(60.0)))
                .andExpect(jsonPath("$.data.items[1].actorName", startsWith("Owner of")))
                .andExpect(jsonPath("$.data.items[2].action", is("PRODUCT_CREATED")));
    }

    @Test
    void productsAndMastersOfAnotherTenantAreInvisible() throws Exception {
        Owner a = registerOwner("Tenant A Pharma");
        Owner b = registerOwner("Tenant B Pharma");
        JsonNode productOfA = createProduct(a, productRequest(a, "Private Product"));

        doGet(b, "/api/v1/products/" + productOfA.get("id").asText())
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code", is("NOT_FOUND")));
        doGet(b, "/api/v1/products?q=private").andExpect(jsonPath("$.data.totalItems", is(0)));
        doGet(b, "/api/v1/products/" + productOfA.get("id").asText() + "/history").andExpect(status().isNotFound());

        // B cannot use A's units or tax categories.
        Map<String, Object> request = productRequest(b, "Borrowed Units");
        request.put("packUnitId", unitId(a, "STRIP"));
        doPost(b, "/api/v1/products", request).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("INVALID_REFERENCE")));
        // Sending A's organization id is refused before anything else.
        getAs(b.cookie(), a.orgId(), null, "/api/v1/products").andExpect(status().isForbidden());
        doGet(b, "/api/v1/units").andExpect(jsonPath("$.data[*].id", org.hamcrest.Matchers.not(hasItem(
                unitId(a, "STRIP").toString()))));
    }
}
