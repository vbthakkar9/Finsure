package com.finsure.pharmacy;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Product setup: seeded units and tax categories, categories, manufacturers and their rules. */
class CatalogSetupIT extends PharmacyTestSupport {

    @Test
    void newOrganizationGetsDefaultUnitsAndTaxCategories() throws Exception {
        Owner owner = registerOwner("Setup Pharma");

        doGet(owner, "/api/v1/units").andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].code", hasItems("TAB", "STRIP", "BTL", "ML")));
        JsonNode taxes = dataOf(doGet(owner, "/api/v1/tax-categories").andExpect(status().isOk()));
        Map<String, JsonNode> byCode = new HashMap<>();
        taxes.forEach(t -> byCode.put(t.get("code").asText(), t));
        assertThat(byCode).containsKeys("GST0", "GST5", "GST18", "EXEMPT");
        JsonNode gst5 = byCode.get("GST5");
        assertThat(gst5.get("taxType").asText()).isEqualTo("TAXABLE");
        assertThat(gst5.get("gstRate").decimalValue()).isEqualByComparingTo("5");
        assertThat(gst5.get("cgstRate").decimalValue()).isEqualByComparingTo("2.5");
        assertThat(gst5.get("sgstRate").decimalValue()).isEqualByComparingTo("2.5");
        assertThat(gst5.get("igstRate").decimalValue()).isEqualByComparingTo("5");
        assertThat(byCode.get("EXEMPT").get("gstRate").decimalValue()).isZero();
    }

    @Test
    void taxCategoriesFollowTheRateRules() throws Exception {
        Owner owner = registerOwner("Tax Pharma");

        JsonNode gst12 = dataOf(doPost(owner, "/api/v1/tax-categories",
                Map.of("code", "gst12", "name", "GST 12%", "taxType", "TAXABLE", "gstRate", 12))
                .andExpect(status().isCreated()));
        assertThat(gst12.get("code").asText()).isEqualTo("GST12");
        assertThat(gst12.get("cgstRate").decimalValue()).isEqualByComparingTo("6");

        doPost(owner, "/api/v1/tax-categories", Map.of("code", "GST12", "name", "Again", "taxType", "TAXABLE", "gstRate", 12))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("DUPLICATE_CODE")));
        doPost(owner, "/api/v1/tax-categories", Map.of("code", "EX2", "name", "Exempt 2", "taxType", "EXEMPT", "gstRate", 5))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("TAX_RATE_NOT_ALLOWED")))
                .andExpect(jsonPath("$.error.fieldErrors[0].field", is("gstRate")));
        doPost(owner, "/api/v1/tax-categories", Map.of("code", "T0", "name", "Taxable zero", "taxType", "TAXABLE", "gstRate", 0))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("TAX_RATE_REQUIRED")));

        // Update with the current version; a stale version is refused.
        String url = "/api/v1/tax-categories/" + gst12.get("id").asText();
        Map<String, Object> update = new HashMap<>(Map.of("code", "GST12", "name", "GST 12% (old slab)",
                "taxType", "TAXABLE", "gstRate", 12, "version", gst12.get("version").asLong()));
        doPut(owner, url, update).andExpect(status().isOk()).andExpect(jsonPath("$.data.name", is("GST 12% (old slab)")));
        doPut(owner, url, update).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code", is("CONCURRENT_MODIFICATION")));
    }

    @Test
    void categoriesHaveAtMostTwoLevelsAndUniqueNames() throws Exception {
        Owner owner = registerOwner("Category Pharma");

        JsonNode medicines = dataOf(doPost(owner, "/api/v1/product-categories", Map.of("name", "Medicines"))
                .andExpect(status().isCreated()));
        UUID medicinesId = UUID.fromString(medicines.get("id").asText());
        JsonNode analgesics = dataOf(doPost(owner, "/api/v1/product-categories",
                Map.of("name", "Analgesics", "parentId", medicinesId)).andExpect(status().isCreated()));
        assertThat(analgesics.get("parentName").asText()).isEqualTo("Medicines");

        doPost(owner, "/api/v1/product-categories", Map.of("name", "medicines"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("DUPLICATE_NAME")));
        // The same name under another parent is fine.
        doPost(owner, "/api/v1/product-categories", Map.of("name", "Analgesics")).andExpect(status().isCreated());
        doPost(owner, "/api/v1/product-categories", Map.of("name", "Opioids", "parentId", analgesics.get("id").asText()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("CATEGORY_DEPTH")));
        // A parent with sub-categories cannot become a sub-category.
        JsonNode other = dataOf(doPost(owner, "/api/v1/product-categories", Map.of("name", "Wellness"))
                .andExpect(status().isCreated()));
        doPut(owner, "/api/v1/product-categories/" + medicinesId, Map.of("name", "Medicines",
                "parentId", other.get("id").asText(), "version", medicines.get("version").asLong()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("CATEGORY_DEPTH")));
        // Active sub-categories block deactivating the parent.
        doPut(owner, "/api/v1/product-categories/" + medicinesId, Map.of("name", "Medicines", "status", "INACTIVE",
                "version", medicines.get("version").asLong()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("IN_USE")));
    }

    @Test
    void mastersUsedByActiveProductsCannotBeDeactivatedAndInactiveOnesCannotBeChosen() throws Exception {
        Owner owner = registerOwner("InUse Pharma");
        UUID manufacturer = createManufacturer(owner, "Sun Pharma");
        doPost(owner, "/api/v1/manufacturers", Map.of("name", "SUN PHARMA"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("DUPLICATE_NAME")));

        Map<String, Object> request = productRequest(owner, "Dolo 650");
        request.put("manufacturerId", manufacturer);
        JsonNode product = createProduct(owner, request);

        JsonNode m = dataOf(doGet(owner, "/api/v1/manufacturers?q=sun")).get("items").get(0);
        doPut(owner, "/api/v1/manufacturers/" + manufacturer, Map.of("name", "Sun Pharma", "status", "INACTIVE",
                "version", m.get("version").asLong()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("IN_USE")));
        JsonNode tax = dataOf(doGet(owner, "/api/v1/tax-categories"));
        JsonNode gst5 = null;
        for (JsonNode t : tax) {
            if ("GST5".equals(t.get("code").asText())) {
                gst5 = t;
            }
        }
        doPut(owner, "/api/v1/tax-categories/" + gst5.get("id").asText(), Map.of("code", "GST5", "name", "GST 5%",
                "taxType", "TAXABLE", "gstRate", 5, "status", "INACTIVE", "version", gst5.get("version").asLong()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("IN_USE")));

        // Once the product is inactive the manufacturer can be deactivated, and is then not selectable.
        updateProduct(owner, product, Map.of("manufacturerId", manufacturer, "status", "INACTIVE"))
                .andExpect(status().isOk());
        doPut(owner, "/api/v1/manufacturers/" + manufacturer, Map.of("name", "Sun Pharma", "status", "INACTIVE",
                "version", m.get("version").asLong()))
                .andExpect(status().isOk());
        Map<String, Object> another = productRequest(owner, "Dolo 500");
        another.put("manufacturerId", manufacturer);
        doPost(owner, "/api/v1/products", another)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("INACTIVE_REFERENCE")))
                .andExpect(jsonPath("$.error.fieldErrors[0].field", is("manufacturerId")));
        doGet(owner, "/api/v1/manufacturers?status=ACTIVE&q=sun").andExpect(jsonPath("$.data.totalItems", is(0)));
    }
}
