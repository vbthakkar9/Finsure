package com.finsure.pharmacy.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Mandatory scenario 14: purchase posting updates stock (and the payable) correctly. */
class PurchaseInvoiceIT extends PurchaseTestSupport {

    @Test
    void intraStateInvoicePostsStockGstAndPayable() throws Exception {
        Owner owner = registerOwner("Purchase Pharma");
        UUID supplier = supplier(owner, "Gujarat Distributors", "24", 0);
        UUID a = product(owner, "Purchase A");
        UUID b = product(owner, "Purchase B");

        Map<String, Object> body = invoice(supplier, "GD/1001", List.of(
                invLine(a, "PA1", 10, 2, 30, 10), invLine(b, "PB1", 5, 0, 40, 0)));
        body.put("supplierTotal", 494);
        JsonNode draft = createInvoice(owner.cookie(), owner, body);
        assertThat(draft.get("status").asText()).isEqualTo("DRAFT");
        assertThat(draft.get("docNo").asText()).startsWith("PUR/");
        assertThat(draft.get("taxMode").asText()).isEqualTo("INTRA");
        assertThat(draft.get("taxableAmount").decimalValue()).isEqualByComparingTo("470");
        assertThat(draft.get("cgstAmount").decimalValue()).isEqualByComparingTo("11.75");
        assertThat(draft.get("sgstAmount").decimalValue()).isEqualByComparingTo("11.75");
        assertThat(draft.get("igstAmount").decimalValue()).isEqualByComparingTo("0");
        assertThat(draft.get("roundOff").decimalValue()).isEqualByComparingTo("0.50");
        assertThat(draft.get("netAmount").decimalValue()).isEqualByComparingTo("494");
        assertThat(draft.get("lines").get(0).get("costPrice").decimalValue()).isEqualByComparingTo("22.50");
        assertThat(batchQtyOrNull(owner.storeId(), a, "PA1")).isNull();

        JsonNode posted = act(owner.cookie(), owner, INVOICES, draft, "submit");
        assertThat(posted.get("status").asText()).isEqualTo("POSTED");
        assertThat(posted.get("dueDate").asText()).isEqualTo(LocalDate.now().plusDays(30).toString());
        assertThat(posted.get("outstanding").decimalValue()).isEqualByComparingTo("494");

        UUID batch = batchId(owner.storeId(), a, "PA1");
        assertThat(batchQty(batch)).isEqualByComparingTo("12");
        assertThat(jdbc.queryForObject("SELECT cost_price FROM stock_batches WHERE id = ?", BigDecimal.class, batch))
                .isEqualByComparingTo("22.50");
        assertThat(jdbc.queryForObject("SELECT supplier_id FROM stock_batches WHERE id = ?", UUID.class, batch))
                .isEqualTo(supplier);
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/ledger?batchId=" + batch)
                .andExpect(jsonPath("$.data.items[0].movementType", is("PURCHASE")))
                .andExpect(jsonPath("$.data.items[0].quantity", is(12.0)));
        assertThat(supplierBalance(supplier)).isEqualByComparingTo("494");

        // A posted invoice can't be edited or cancelled.
        body.put("version", posted.get("version").asLong());
        putAs(owner.cookie(), owner.orgId(), owner.storeId(), INVOICES + "/" + posted.get("id").asText(), body)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("INVALID_STATUS")));
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), INVOICES + "/" + posted.get("id").asText() + "/cancel",
                Map.of("version", posted.get("version").asLong()))
                .andExpect(status().isConflict());
    }

    @Test
    void interStateInvoiceUsesIgstAndRulesAreEnforced() throws Exception {
        Owner owner = registerOwner("Inter State Pharma");
        UUID mh = supplier(owner, "Mumbai Pharma Agencies", "27", 0);
        UUID p = product(owner, "Inter Product");

        JsonNode posted = postedInvoice(owner, invoice(mh, "MH-77", List.of(invLine(p, "IS1", 10, 2, 30, 10))));
        assertThat(posted.get("taxMode").asText()).isEqualTo("INTER");
        assertThat(posted.get("igstAmount").decimalValue()).isEqualByComparingTo("13.50");
        assertThat(posted.get("cgstAmount").decimalValue()).isEqualByComparingTo("0");
        assertThat(posted.get("netAmount").decimalValue()).isEqualByComparingTo("284");

        // The same supplier bill can't be entered twice (case-insensitive).
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), INVOICES, invoice(mh, "mh-77", List.of(invLine(p, "IS2", 1, 0, 30, 0))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code", is("DUPLICATE_SUPPLIER_INVOICE")))
                .andExpect(jsonPath("$.error.fieldErrors[0].field", is("supplierInvoiceNo")));

        // The bill total must agree with the lines (within one rupee).
        Map<String, Object> mismatch = invoice(mh, "MH-78", List.of(invLine(p, "IS3", 10, 0, 30, 0)));
        mismatch.put("supplierTotal", 400);
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), INVOICES, mismatch)
                .andExpect(jsonPath("$.error.code", is("TOTAL_MISMATCH")));

        Map<String, Object> expired = invLine(p, "IS4", 1, 0, 30, 0);
        expired.put("expiryDate", LocalDate.now().minusDays(1).toString());
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), INVOICES, invoice(mh, "MH-79", List.of(expired)))
                .andExpect(jsonPath("$.error.code", is("BATCH_EXPIRED")))
                .andExpect(jsonPath("$.error.fieldErrors[0].field", is("lines.0.expiryDate")));

        Map<String, Object> aboveMrp = invLine(p, "IS5", 1, 0, 60, 0);
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), INVOICES, invoice(mh, "MH-80", List.of(aboveMrp)))
                .andExpect(jsonPath("$.error.code", is("PRICE_RULE")));

        setConfig(owner, "ORGANIZATION", owner.orgId(), "purchase.free_quantity_enabled", false);
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), INVOICES, invoice(mh, "MH-81", List.of(invLine(p, "IS6", 5, 1, 30, 0))))
                .andExpect(jsonPath("$.error.code", is("FREE_QUANTITY_DISABLED")));
    }

    @Test
    void approvalRequiredInvoicesWaitForAnotherUser() throws Exception {
        Owner owner = registerOwner("Purchase Approval Pharma");
        setConfig(owner, "STORE", owner.storeId(), "purchase.approval_required", true);
        UUID supplier = supplier(owner, "Approval Supplier", "24", 0);
        UUID p = product(owner, "Approval Product");
        Cookie manager = storeMemberWithRole(owner, owner.storeId(), "STORE_MANAGER", "pmgr");

        JsonNode pending = act(manager, owner, INVOICES,
                createInvoice(manager, owner, invoice(supplier, "AP-1", List.of(invLine(p, "AP1", 4, 0, 30, 0)))), "submit");
        assertThat(pending.get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(balanceQty(owner.storeId(), p)).isEqualByComparingTo("0");
        postAs(manager, owner.orgId(), owner.storeId(), INVOICES + "/" + pending.get("id").asText() + "/approve",
                Map.of("version", pending.get("version").asLong()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code", is("SELF_APPROVAL_NOT_ALLOWED")));

        JsonNode posted = act(owner.cookie(), owner, INVOICES, pending, "approve");
        assertThat(posted.get("status").asText()).isEqualTo("POSTED");
        assertThat(balanceQty(owner.storeId(), p)).isEqualByComparingTo("4");

        // A rejected bill can be entered again.
        JsonNode second = act(manager, owner, INVOICES,
                createInvoice(manager, owner, invoice(supplier, "AP-2", List.of(invLine(p, "AP2", 1, 0, 30, 0)))), "submit");
        dataOf(postAs(owner.cookie(), owner.orgId(), owner.storeId(), INVOICES + "/" + second.get("id").asText() + "/reject",
                Map.of("version", second.get("version").asLong(), "reason", "Wrong rate")).andExpect(status().isOk()));
        createInvoice(manager, owner, invoice(supplier, "AP-2", List.of(invLine(p, "AP2", 1, 0, 30, 0))));
    }

    @Test
    void buyingTheSameBatchAgainAveragesItsCost() throws Exception {
        Owner owner = registerOwner("Rebuy Pharma");
        UUID supplier = supplier(owner, "Rebuy Supplier", "24", 0);
        UUID p = product(owner, "Rebuy Product");
        postedInvoice(owner, invoice(supplier, "RB-1", List.of(invLine(p, "RB1", 10, 0, 20, 0))));
        postedInvoice(owner, invoice(supplier, "RB-2", List.of(invLine(p, "RB1", 10, 0, 30, 0))));
        UUID batch = batchId(owner.storeId(), p, "RB1");
        assertThat(batchQty(batch)).isEqualByComparingTo("20");
        assertThat(jdbc.queryForObject("SELECT cost_price FROM stock_batches WHERE id = ?", BigDecimal.class, batch))
                .isEqualByComparingTo("25");
        // A different expiry for the same batch number is still refused.
        Map<String, Object> other = invLine(p, "RB1", 1, 0, 20, 0);
        other.put("expiryDate", LocalDate.now().plusYears(3).toString());
        JsonNode draft = createInvoice(owner.cookie(), owner, invoice(supplier, "RB-3", List.of(other)));
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), INVOICES + "/" + draft.get("id").asText() + "/submit",
                Map.of("version", draft.get("version").asLong()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("BATCH_MISMATCH")));
    }

    private BigDecimal batchQtyOrNull(UUID storeId, UUID productId, String batchNo) {
        List<BigDecimal> q = jdbc.queryForList(
                "SELECT quantity_available FROM stock_batches WHERE store_id = ? AND product_id = ? AND batch_no = ?",
                BigDecimal.class, storeId, productId, batchNo);
        return q.isEmpty() ? null : q.get(0);
    }
}
