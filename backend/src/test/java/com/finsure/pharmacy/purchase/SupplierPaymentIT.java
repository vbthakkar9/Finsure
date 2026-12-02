package com.finsure.pharmacy.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SupplierPaymentIT extends PurchaseTestSupport {

    private static Map<String, Object> payment(UUID supplier, String mode, Object amount, List<Map<String, Object>> allocations) {
        Map<String, Object> body = new HashMap<>();
        body.put("supplierId", supplier);
        body.put("mode", mode);
        body.put("amount", amount);
        body.put("allocations", allocations);
        if (!"CASH".equals(mode)) {
            body.put("reference", "UTR123456");
        }
        return body;
    }

    @Test
    void paymentsSettleInvoicesAndTheLedgerRunsFromTheOpeningBalance() throws Exception {
        Owner owner = registerOwner("Payment Pharma");
        UUID supplier = supplier(owner, "Payment Supplier", "24", 1000);
        UUID p = product(owner, "Paid Product");
        JsonNode inv1 = postedInvoice(owner, invoice(supplier, "PY-1", List.of(invLine(p, "PY1", 10, 0, 30, 0)))); // 315
        JsonNode inv2 = postedInvoice(owner, invoice(supplier, "PY-2", List.of(invLine(p, "PY2", 20, 0, 30, 0)))); // 630
        String id1 = inv1.get("id").asText();
        String id2 = inv2.get("id").asText();

        Map<String, Object> noRef = payment(supplier, "UPI", 100, List.of());
        noRef.remove("reference");
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), PAYMENTS, noRef)
                .andExpect(jsonPath("$.error.code", is("REFERENCE_REQUIRED")));
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), PAYMENTS,
                payment(supplier, "CASH", 100, List.of(Map.of("invoiceId", id1, "amount", 200))))
                .andExpect(jsonPath("$.error.code", is("ALLOCATION_EXCEEDS_PAYMENT")));
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), PAYMENTS,
                payment(supplier, "CASH", 500, List.of(Map.of("invoiceId", id1, "amount", 400))))
                .andExpect(jsonPath("$.error.code", is("ALLOCATION_EXCEEDS_OUTSTANDING")))
                .andExpect(jsonPath("$.error.fieldErrors[0].field", is("allocations.0.amount")));

        // 500 by bank: 315 settles PY-1, 100 goes to PY-2, 85 stays as an advance.
        JsonNode paid = dataOf(postAs(owner.cookie(), owner.orgId(), owner.storeId(), PAYMENTS,
                payment(supplier, "BANK_TRANSFER", 500, List.of(Map.of("invoiceId", id1, "amount", 315),
                        Map.of("invoiceId", id2, "amount", 100))))
                .andExpect(status().isCreated()));
        assertThat(paid.get("paymentNo").asText()).startsWith("PAY/");
        assertThat(paid.get("unallocatedAmount").decimalValue()).isEqualByComparingTo("85");

        JsonNode ledger = dataOf(getAs(owner.cookie(), owner.orgId(), null, "/api/v1/suppliers/" + supplier + "/ledger"));
        assertThat(ledger.get("organizationWide").asBoolean()).isTrue();
        assertThat(ledger.get("openingBalance").decimalValue()).isEqualByComparingTo("1000");
        assertThat(ledger.get("closingBalance").decimalValue()).isEqualByComparingTo("1445"); // 1000 + 315 + 630 - 500
        assertThat(ledger.get("entries").size()).isEqualTo(3);
        assertThat(ledger.get("entries").get(2).get("balance").decimalValue()).isEqualByComparingTo("1445");
        assertThat(ledger.get("outstandingInvoices").size()).isEqualTo(1);
        assertThat(ledger.get("outstandingInvoices").get(0).get("outstanding").decimalValue()).isEqualByComparingTo("530");
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), INVOICES + "?outstanding=true")
                .andExpect(jsonPath("$.data.totalItems", is(1)));

        // Cancelling the payment restores what is owed.
        JsonNode cancelled = dataOf(postAs(owner.cookie(), owner.orgId(), owner.storeId(),
                PAYMENTS + "/" + paid.get("id").asText() + "/cancel",
                Map.of("version", paid.get("version").asLong(), "reason", "Bounced"))
                .andExpect(status().isOk()));
        assertThat(cancelled.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(supplierBalance(supplier)).isEqualByComparingTo("1945");
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), INVOICES + "/" + id1)
                .andExpect(jsonPath("$.data.paidAmount", is(0.0)));

        // The supplier ledger is append-only.
        assertThatThrownBy(() -> jdbc.update("DELETE FROM supplier_ledger_entries WHERE supplier_id = ?", supplier))
                .hasMessageContaining("append-only");
    }

    @Test
    void rolesAndIsolation() throws Exception {
        Owner owner = registerOwner("Purchase Roles Pharma");
        Owner other = registerOwner("Purchase Other Pharma");
        UUID supplier = supplier(owner, "Roles Supplier", "24", 0);
        UUID p = product(owner, "Roles Product");
        JsonNode inv = postedInvoice(owner, invoice(supplier, "RL-1", List.of(invLine(p, "RL1", 2, 0, 30, 0))));

        Cookie billing = storeMemberWithRole(owner, owner.storeId(), "BILLING_OPERATOR", "pbill");
        getAs(billing, owner.orgId(), owner.storeId(), INVOICES).andExpect(status().isForbidden());
        postAs(billing, owner.orgId(), owner.storeId(), INVOICES, invoice(supplier, "RL-2", List.of(invLine(p, "RL2", 1, 0, 30, 0))))
                .andExpect(status().isForbidden());

        Cookie accountant = orgMemberWithRole(owner, "ACCOUNTANT", "pacct");
        getAs(accountant, owner.orgId(), null, "/api/v1/suppliers/" + supplier + "/ledger").andExpect(status().isOk());
        postAs(accountant, owner.orgId(), owner.storeId(), INVOICES, invoice(supplier, "RL-3", List.of(invLine(p, "RL3", 1, 0, 30, 0))))
                .andExpect(status().isForbidden());
        postAs(accountant, owner.orgId(), owner.storeId(), PAYMENTS, payment(supplier, "CASH", 10, List.of()))
                .andExpect(status().isCreated());

        getAs(other.cookie(), other.orgId(), other.storeId(), INVOICES + "/" + inv.get("id").asText())
                .andExpect(status().isNotFound());
        getAs(other.cookie(), other.orgId(), null, "/api/v1/suppliers/" + supplier + "/ledger")
                .andExpect(status().isNotFound());
        postAs(other.cookie(), other.orgId(), other.storeId(), PAYMENTS, payment(supplier, "CASH", 10, List.of()))
                .andExpect(jsonPath("$.error.code", is("INVALID_REFERENCE")));

        endSubscription(owner.orgId());
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), INVOICES).andExpect(status().isOk());
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), PAYMENTS, payment(supplier, "CASH", 10, List.of()))
                .andExpect(jsonPath("$.error.code", is("SUBSCRIPTION_ENDED")));
    }
}
