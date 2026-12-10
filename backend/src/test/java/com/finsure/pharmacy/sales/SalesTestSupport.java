package com.finsure.pharmacy.sales;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.pharmacy.purchase.PurchaseTestSupport;
import jakarta.servlet.http.Cookie;
import org.springframework.test.web.servlet.ResultActions;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Helpers for the sales tests. Stock comes from opening stock (selling price 45, MRP 50, GST 5%). */
public abstract class SalesTestSupport extends PurchaseTestSupport {

    protected static final String SALES = "/api/v1/sales-invoices";
    protected static final String SALES_RETURNS = "/api/v1/sales-returns";
    protected static final String RECEIPTS = "/api/v1/customer-receipts";

    /** Sales tests bill from a REGULAR (GST-registered) store unless they say otherwise. */
    @Override
    protected Owner registerOwner(String businessName) throws Exception {
        return registerOwner(businessName, true);
    }

    /** Switches the owner's store to another GST scheme through the stores API. */
    protected void setGstScheme(Owner owner, String scheme) throws Exception {
        setGstScheme(owner, scheme, null, null);
    }

    /** As {@link #setGstScheme(Owner, String)}, also setting the store's GSTIN and legal name when given. */
    protected void setGstScheme(Owner owner, String scheme, String gstin, String legalName) throws Exception {
        JsonNode store = dataOf(getAs(owner.cookie(), owner.orgId(), null, "/api/v1/stores/" + owner.storeId())
                .andExpect(status().isOk()));
        Map<String, Object> details = new HashMap<>();
        details.put("name", store.get("name").asText());
        details.put("stateCode", store.get("stateCode").asText());
        details.put("gstScheme", scheme);
        if (gstin != null) {
            details.put("gstin", gstin);
            details.put("gstLegalName", legalName);
        }
        Map<String, Object> body = new HashMap<>();
        body.put("store", details);
        body.put("status", "ACTIVE");
        body.put("version", store.get("version").asLong());
        putAs(owner.cookie(), owner.orgId(), null, "/api/v1/stores/" + owner.storeId(), body).andExpect(status().isOk());
    }

    protected static Map<String, Object> line(UUID productId, UUID batchId, Object qty, Object discount) {
        Map<String, Object> l = new HashMap<>();
        l.put("productId", productId);
        l.put("batchId", batchId);
        l.put("quantity", qty);
        l.put("discountPercent", discount);
        return l;
    }

    protected static Map<String, Object> pay(String mode, Object amount) {
        Map<String, Object> p = new HashMap<>();
        p.put("mode", mode);
        p.put("amount", amount);
        if (!"CASH".equals(mode) && !"CREDIT".equals(mode)) {
            p.put("reference", "TXN1");
        }
        return p;
    }

    protected static Map<String, Object> sale(List<Map<String, Object>> lines, List<Map<String, Object>> payments) {
        Map<String, Object> body = new HashMap<>();
        body.put("clientRequestId", UUID.randomUUID().toString());
        body.put("lines", lines);
        body.put("payments", payments);
        return body;
    }

    protected ResultActions sell(Cookie cookie, Owner owner, Map<String, Object> body) throws Exception {
        return postAs(cookie, owner.orgId(), owner.storeId(), SALES, body);
    }

    protected JsonNode sold(Owner owner, Map<String, Object> body) throws Exception {
        return dataOf(sell(owner.cookie(), owner, body).andExpect(status().isCreated()));
    }

    protected UUID customer(Owner owner, String name, Object creditLimit, String gstinState) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("creditLimit", creditLimit);
        body.put("creditDays", 15);
        if (gstinState != null) {
            body.put("gstin", gstin(gstinState, randomPan()));
        }
        return UUID.fromString(dataOf(doPost(owner, "/api/v1/customers", body).andExpect(status().isCreated()))
                .get("id").asText());
    }

    protected java.math.BigDecimal customerBalance(UUID customerId) {
        return jdbc.queryForObject("""
                SELECT c.opening_balance + coalesce((SELECT sum(debit - credit) FROM customer_ledger_entries e
                                                     WHERE e.customer_id = c.id), 0)
                FROM customers c WHERE c.id = ?""", java.math.BigDecimal.class, customerId);
    }
}
