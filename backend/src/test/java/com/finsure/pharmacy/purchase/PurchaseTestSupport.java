package com.finsure.pharmacy.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.pharmacy.inventory.InventoryTestSupport;
import jakarta.servlet.http.Cookie;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Helpers for the purchase tests: suppliers, invoice lines, posting. */
public abstract class PurchaseTestSupport extends InventoryTestSupport {

    protected static final String INVOICES = "/api/v1/purchase-invoices";
    protected static final String ORDERS = "/api/v1/purchase-orders";
    protected static final String RETURNS = "/api/v1/purchase-returns";
    protected static final String PAYMENTS = "/api/v1/supplier-payments";

    /**
     * Purchase (and sales) tests run in a REGULAR (GST-registered) store unless they say otherwise,
     * so the GST paid on purchases is input tax credit and stays out of the stock cost.
     */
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

    /** A supplier in the given state (owner stores are in Gujarat, 24), with 30 credit days. */
    protected UUID supplier(Owner owner, String name, String stateCode, Object openingBalance) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("gstin", gstin(stateCode, randomPan()));
        body.put("creditDays", 30);
        body.put("openingBalance", openingBalance);
        return UUID.fromString(dataOf(doPost(owner, "/api/v1/suppliers", body).andExpect(status().isCreated()))
                .get("id").asText());
    }

    protected static Map<String, Object> invLine(UUID productId, String batchNo, Object qty, Object free, Object rate,
                                                 Object discountPercent) {
        Map<String, Object> l = new HashMap<>();
        l.put("productId", productId);
        l.put("batchNo", batchNo);
        l.put("expiryDate", LocalDate.now().plusYears(2).toString());
        l.put("mrp", 50.00);
        l.put("quantity", qty);
        l.put("freeQuantity", free);
        l.put("rate", rate);
        l.put("discountPercent", discountPercent);
        return l;
    }

    protected static Map<String, Object> invoice(UUID supplierId, String billNo, List<Map<String, Object>> lines) {
        Map<String, Object> body = new HashMap<>();
        body.put("supplierId", supplierId);
        body.put("supplierInvoiceNo", billNo);
        body.put("supplierInvoiceDate", LocalDate.now().toString());
        body.put("lines", lines);
        return body;
    }

    protected JsonNode createInvoice(Cookie cookie, Owner owner, Map<String, Object> body) throws Exception {
        return dataOf(postAs(cookie, owner.orgId(), owner.storeId(), INVOICES, body).andExpect(status().isCreated()));
    }

    protected JsonNode act(Cookie cookie, Owner owner, String base, JsonNode doc, String action) throws Exception {
        return dataOf(postAs(cookie, owner.orgId(), owner.storeId(), base + "/" + doc.get("id").asText() + "/" + action,
                Map.of("version", doc.get("version").asLong())).andExpect(status().isOk()));
    }

    /** Enters and posts an invoice as the owner (approval is off by default). */
    protected JsonNode postedInvoice(Owner owner, Map<String, Object> body) throws Exception {
        JsonNode posted = act(owner.cookie(), owner, INVOICES, createInvoice(owner.cookie(), owner, body), "submit");
        if (!"POSTED".equals(posted.get("status").asText())) {
            throw new AssertionError("Invoice not posted: " + posted);
        }
        return posted;
    }

    protected BigDecimal supplierBalance(UUID supplierId) {
        return jdbc.queryForObject("""
                SELECT s.opening_balance + coalesce((SELECT sum(credit - debit) FROM supplier_ledger_entries e
                                                     WHERE e.supplier_id = s.id), 0)
                FROM suppliers s WHERE s.id = ?""", BigDecimal.class, supplierId);
    }
}
