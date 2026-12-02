package com.finsure.pharmacy.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.pharmacy.PharmacyTestSupport;
import jakarta.servlet.http.Cookie;
import org.springframework.http.MediaType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Helpers for the inventory tests: products, opening stock, documents and store settings. */
public abstract class InventoryTestSupport extends PharmacyTestSupport {

    protected static final String DOCS = "/api/v1/inventory-documents";

    protected UUID product(Owner owner, String name) throws Exception {
        return UUID.fromString(createProduct(owner, productRequest(owner, name)).get("id").asText());
    }

    protected static Map<String, Object> newBatch(UUID productId, String batchNo, LocalDate expiry, Object qty,
                                                  Object cost) {
        Map<String, Object> line = new HashMap<>();
        line.put("productId", productId);
        line.put("batchNo", batchNo);
        line.put("mfgDate", LocalDate.now().minusMonths(2).toString());
        line.put("expiryDate", expiry.toString());
        line.put("mrp", 50.00);
        line.put("costPrice", cost);
        line.put("sellingPrice", 45.00);
        line.put("quantity", qty);
        return line;
    }

    protected static Map<String, Object> batchLine(UUID productId, UUID batchId, Object qty, String reason) {
        Map<String, Object> line = new HashMap<>();
        line.put("productId", productId);
        line.put("batchId", batchId);
        line.put("quantity", qty);
        line.put("reasonCode", reason);
        return line;
    }

    protected static Map<String, Object> doc(String type, List<Map<String, Object>> lines) {
        Map<String, Object> body = new HashMap<>();
        body.put("docType", type);
        body.put("lines", lines);
        body.put("reason", type + " test");
        return body;
    }

    protected JsonNode createDoc(Cookie cookie, Owner owner, UUID storeId, Map<String, Object> body) throws Exception {
        return dataOf(postAs(cookie, owner.orgId(), storeId, DOCS, body).andExpect(status().isCreated()));
    }

    protected JsonNode action(Cookie cookie, Owner owner, UUID storeId, JsonNode doc, String action) throws Exception {
        return dataOf(postAs(cookie, owner.orgId(), storeId, DOCS + "/" + doc.get("id").asText() + "/" + action,
                Map.of("version", doc.get("version").asLong())).andExpect(status().isOk()));
    }

    /** Creates and submits opening stock of one batch at the store; returns the batch id. */
    protected UUID openingStock(Owner owner, UUID storeId, UUID productId, String batchNo, LocalDate expiry,
                                Object qty, Object cost) throws Exception {
        JsonNode doc = createDoc(owner.cookie(), owner, storeId,
                doc("OPENING", List.of(newBatch(productId, batchNo, expiry, qty, cost))));
        JsonNode posted = action(owner.cookie(), owner, storeId, doc, "submit");
        if (!"POSTED".equals(posted.get("status").asText())) {
            throw new AssertionError("Opening stock not posted: " + posted);
        }
        return batchId(storeId, productId, batchNo);
    }

    protected UUID batchId(UUID storeId, UUID productId, String batchNo) {
        return jdbc.queryForObject("SELECT id FROM stock_batches WHERE store_id = ? AND product_id = ? AND batch_no = ?",
                UUID.class, storeId, productId, batchNo);
    }

    protected BigDecimal batchQty(UUID batchId) {
        return jdbc.queryForObject("SELECT quantity_available FROM stock_batches WHERE id = ?", BigDecimal.class, batchId);
    }

    protected BigDecimal balanceQty(UUID storeId, UUID productId) {
        List<BigDecimal> q = jdbc.queryForList("SELECT quantity FROM stock_balances WHERE store_id = ? AND product_id = ?",
                BigDecimal.class, storeId, productId);
        return q.isEmpty() ? BigDecimal.ZERO : q.get(0);
    }

    protected BigDecimal movementSum(UUID storeId, UUID productId) {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(quantity), 0) FROM stock_movements WHERE store_id = ? AND product_id = ?""",
                BigDecimal.class, storeId, productId);
    }

    /** Sets a configuration value at a scope as the owner. */
    protected void setConfig(Owner owner, String scope, UUID scopeId, String key, Object value) throws Exception {
        mvc.perform(withContext(put("/api/v1/configurations/" + scope + "/" + scopeId + "/" + key), owner.cookie(),
                        owner.orgId(), null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("value", value))))
                .andExpect(status().isOk());
    }

}
