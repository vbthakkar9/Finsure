package com.finsure.pharmacy;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.common.validation.Barcodes;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Barcodes: unique per organization, check digits, generation, primary barcode and lookup. */
class BarcodeIT extends PharmacyTestSupport {

    @Test
    void barcodesAreUniqueWithinTheOrganizationOnly() throws Exception {
        Owner a = registerOwner("Barcode A Pharma");
        Owner b = registerOwner("Barcode B Pharma");
        JsonNode first = createProduct(a, productRequest(a, "Dolo 650"));
        JsonNode second = createProduct(a, productRequest(a, "Calpol 650"));

        doPost(a, "/api/v1/products/" + first.get("id").asText() + "/barcodes", Map.of("barcode", "8901030865275"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data[0].barcodeType", is("EAN13")))
                .andExpect(jsonPath("$.data[0].primary", is(true)));
        doPost(a, "/api/v1/products/" + second.get("id").asText() + "/barcodes", Map.of("barcode", "8901030865275"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code", is("DUPLICATE_BARCODE")))
                .andExpect(jsonPath("$.error.message", containsString("Dolo 650")));

        // Another business may use the same manufacturer barcode.
        JsonNode other = createProduct(b, productRequest(b, "Dolo 650"));
        doPost(b, "/api/v1/products/" + other.get("id").asText() + "/barcodes", Map.of("barcode", "8901030865275"))
                .andExpect(status().isCreated());
    }

    @Test
    void validatesCheckDigitsAndGeneratesInStoreCodes() throws Exception {
        Owner owner = registerOwner("Generate Pharma");
        String id = createProduct(owner, productRequest(owner, "Becosules")).get("id").asText();

        doPost(owner, "/api/v1/products/" + id + "/barcodes", Map.of("barcode", "8901030865279"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("INVALID_BARCODE")))
                .andExpect(jsonPath("$.error.fieldErrors[0].field", is("barcode")));

        JsonNode generated = dataOf(doPost(owner, "/api/v1/products/" + id + "/barcodes/generate", null)
                .andExpect(status().isCreated()));
        String code = generated.get(0).get("barcode").asText();
        assertThat(code).hasSize(13).startsWith("2");
        assertThat(Barcodes.isValid(code)).isTrue();
        assertThat(generated.get(0).get("barcodeType").asText()).isEqualTo("INTERNAL");

        JsonNode two = dataOf(doPost(owner, "/api/v1/products/" + id + "/barcodes/generate", null));
        assertThat(two.get(1).get("barcode").asText()).isNotEqualTo(code);
        assertThat(two.get(1).get("primary").asBoolean()).isFalse();
    }

    @Test
    void primaryBarcodeMovesAndLookupFindsTheProduct() throws Exception {
        Owner owner = registerOwner("Primary Pharma");
        Map<String, Object> request = productRequest(owner, "Limcee");
        request.put("barcode", "PCM-500");
        JsonNode product = createProduct(owner, request);
        String id = product.get("id").asText();
        assertThat(product.get("barcodes").get(0).get("primary").asBoolean()).isTrue();

        JsonNode barcodes = dataOf(doPost(owner, "/api/v1/products/" + id + "/barcodes", Map.of("barcode", "96385074")));
        String secondId = barcodes.get(1).get("id").asText();
        JsonNode afterPrimary = dataOf(doPost(owner, "/api/v1/products/" + id + "/barcodes/" + secondId + "/make-primary", null)
                .andExpect(status().isOk()));
        assertThat(afterPrimary.get(0).get("primary").asBoolean()).isFalse();
        assertThat(afterPrimary.get(1).get("primary").asBoolean()).isTrue();

        doGet(owner, "/api/v1/products/lookup?barcode=pcm-500").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name", is("Limcee")));
        doGet(owner, "/api/v1/products/lookup?barcode=0000").andExpect(status().isNotFound());

        // Removing the primary barcode promotes the remaining one.
        JsonNode remaining = dataOf(mvcDelete(owner, "/api/v1/products/" + id + "/barcodes/" + secondId));
        assertThat(remaining).hasSize(1);
        assertThat(remaining.get(0).get("barcode").asText()).isEqualTo("PCM-500");
        assertThat(remaining.get(0).get("primary").asBoolean()).isTrue();
    }

    private org.springframework.test.web.servlet.ResultActions mvcDelete(Owner owner, String url) throws Exception {
        return deleteAs(owner.cookie(), owner.orgId(), null, url).andExpect(status().isOk());
    }
}
