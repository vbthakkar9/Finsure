package com.finsure.pharmacy;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Request helpers for the pharmacy master data tests. */
public abstract class PharmacyTestSupport extends AbstractIntegrationTest {

    protected ResultActions getAs(Cookie cookie, UUID orgId, UUID storeId, String url) throws Exception {
        return mvc.perform(withContext(get(url), cookie, orgId, storeId));
    }

    protected ResultActions postAs(Cookie cookie, UUID orgId, UUID storeId, String url, Object body) throws Exception {
        return mvc.perform(jsonBody(withContext(post(url), cookie, orgId, storeId), body));
    }

    protected ResultActions putAs(Cookie cookie, UUID orgId, UUID storeId, String url, Object body) throws Exception {
        return mvc.perform(jsonBody(withContext(put(url), cookie, orgId, storeId), body));
    }

    protected ResultActions deleteAs(Cookie cookie, UUID orgId, UUID storeId, String url) throws Exception {
        return mvc.perform(withContext(delete(url), cookie, orgId, storeId));
    }

    private MockHttpServletRequestBuilder jsonBody(MockHttpServletRequestBuilder builder, Object body) throws Exception {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body == null ? "{}" : json.writeValueAsString(body));
    }

    protected ResultActions doGet(Owner owner, String url) throws Exception {
        return getAs(owner.cookie(), owner.orgId(), null, url);
    }

    protected ResultActions doPost(Owner owner, String url, Object body) throws Exception {
        return postAs(owner.cookie(), owner.orgId(), null, url, body);
    }

    protected ResultActions doPut(Owner owner, String url, Object body) throws Exception {
        return putAs(owner.cookie(), owner.orgId(), null, url, body);
    }

    protected JsonNode dataOf(ResultActions actions) throws Exception {
        return data(actions.andReturn());
    }

    /** Id of the organization's (seeded) unit or tax category with the given code. */
    protected UUID unitId(Owner owner, String code) {
        return jdbc.queryForObject("SELECT id FROM units WHERE organization_id = ? AND code = ?", UUID.class, owner.orgId(), code);
    }

    protected UUID taxId(Owner owner, String code) {
        return jdbc.queryForObject("SELECT id FROM tax_categories WHERE organization_id = ? AND code = ?", UUID.class,
                owner.orgId(), code);
    }

    protected UUID createManufacturer(Owner owner, String name) throws Exception {
        JsonNode m = dataOf(doPost(owner, "/api/v1/manufacturers", Map.of("name", name)).andExpect(status().isCreated()));
        return UUID.fromString(m.get("id").asText());
    }

    /** A valid product request: a strip of 10 tablets, GST 5%, MRP 50, selling price 45. */
    protected Map<String, Object> productRequest(Owner owner, String name) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("genericName", "Paracetamol");
        body.put("productType", "MEDICINE");
        body.put("dosageForm", "TABLET");
        body.put("strength", "500 mg");
        body.put("packUnitId", unitId(owner, "STRIP"));
        body.put("baseUnitId", unitId(owner, "TAB"));
        body.put("unitsPerPack", 10);
        body.put("allowLooseSale", true);
        body.put("hsnCode", "30049099");
        body.put("taxCategoryId", taxId(owner, "GST5"));
        body.put("mrp", 50.00);
        body.put("purchasePrice", 32.00);
        body.put("sellingPrice", 45.00);
        body.put("ptr", 38.00);
        body.put("pts", 35.00);
        body.put("schedule", "NONE");
        body.put("prescriptionRequired", false);
        return body;
    }

    protected JsonNode createProduct(Owner owner, Map<String, Object> body) throws Exception {
        return dataOf(doPost(owner, "/api/v1/products", body).andExpect(status().isCreated()));
    }

    /** A member with a store-level role at the store; returns their session. */
    protected Cookie storeMemberWithRole(Owner owner, UUID storeId, String roleCode, String prefix) throws Exception {
        String email = uniqueEmail(prefix);
        UUID user = createUser(email);
        UUID tenant = tenantOf(owner.orgId());
        addOrgMember(tenant, owner.orgId(), user);
        assignStoreRole(tenant, storeId, user, roleCode);
        return login(email, PASSWORD);
    }

    /** Updates a product with the stored version: the body's other fields replace the product. */
    protected ResultActions updateProduct(Owner owner, JsonNode product, Map<String, Object> changes) throws Exception {
        Map<String, Object> body = productRequest(owner, product.get("name").asText());
        body.put("strength", product.get("strength").isNull() ? null : product.get("strength").asText());
        body.put("mrp", product.get("mrp").decimalValue());
        body.put("sellingPrice", product.get("sellingPrice").decimalValue());
        body.put("version", product.get("version").asLong());
        body.putAll(changes);
        return doPut(owner, "/api/v1/products/" + product.get("id").asText(), body);
    }
}
