package com.finsure.pharmacy.sales;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Mandatory scenarios 13 (no overselling) and 16 (returns reverse stock and money), plus receipts. */
class SalesReturnAndReceiptIT extends SalesTestSupport {

    @Test
    void concurrentSalesCantOversell() throws Exception {
        Owner owner = registerOwner("Rush Hour Pharma");
        UUID p = product(owner, "Last Packs");
        UUID batch = openingStock(owner, owner.storeId(), p, "LP1", LocalDate.now().plusYears(1), 3, 30);
        int n = 6;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Map<String, Object> body = sale(List.of(line(p, batch, 1, 0)), List.of(pay("CASH", 45)));
                Callable<Integer> call = () -> {
                    start.await();
                    MvcResult r = mvc.perform(withContext(post(SALES), owner.cookie(), owner.orgId(), owner.storeId())
                            .contentType("application/json").content(json.writeValueAsString(body))).andReturn();
                    return r.getResponse().getStatus();
                };
                results.add(pool.submit(call));
            }
            start.countDown();
            int ok = 0;
            for (Future<Integer> f : results) {
                if (f.get() == 201) {
                    ok++;
                }
            }
            assertThat(ok).isEqualTo(3);
        } finally {
            pool.shutdownNow();
        }
        assertThat(batchQty(batch)).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sales_invoices WHERE store_id = ?", Integer.class,
                owner.storeId())).isEqualTo(3);
    }

    @Test
    void returnsRefundOrCreditTheCustomer() throws Exception {
        Owner owner = registerOwner("Sales Return Pharma");
        UUID p = product(owner, "Returned Item");
        UUID batch = openingStock(owner, owner.storeId(), p, "RT1", LocalDate.now().plusYears(1), 10, 30);
        JsonNode cash = sold(owner, sale(List.of(line(p, batch, 2, 0)), List.of(pay("CASH", 90))));
        String lineId = cash.get("lines").get(0).get("id").asText();

        postAs(owner.cookie(), owner.orgId(), owner.storeId(), SALES_RETURNS, Map.of("invoiceId", cash.get("id").asText(),
                "refundMode", "CASH", "lines", List.of(Map.of("invoiceLineId", lineId, "quantity", 3))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("RETURN_EXCEEDS_INVOICE")));
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), SALES_RETURNS, Map.of("invoiceId", cash.get("id").asText(),
                "refundMode", "CREDIT_NOTE", "lines", List.of(Map.of("invoiceLineId", lineId, "quantity", 1))))
                .andExpect(jsonPath("$.error.code", is("CUSTOMER_REQUIRED")));

        JsonNode cn = dataOf(postAs(owner.cookie(), owner.orgId(), owner.storeId(), SALES_RETURNS,
                Map.of("invoiceId", cash.get("id").asText(), "refundMode", "CASH", "reason", "Wrong medicine",
                        "lines", List.of(Map.of("invoiceLineId", lineId, "quantity", 1))))
                .andExpect(status().isCreated()));
        assertThat(cn.get("creditNoteNo").asText()).startsWith("CN/");
        assertThat(cn.get("netAmount").decimalValue()).isEqualByComparingTo("45");
        assertThat(cn.get("taxableAmount").decimalValue()).isEqualByComparingTo("42.86");
        assertThat(batchQty(batch)).isEqualByComparingTo("9");
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), "/api/v1/stock/ledger?batchId=" + batch)
                .andExpect(jsonPath("$.data.items[0].movementType", is("SALE_RETURN")));
        JsonNode after = dataOf(getAs(owner.cookie(), owner.orgId(), owner.storeId(), SALES + "/" + cash.get("id").asText()));
        assertThat(after.get("returnedAmount").decimalValue()).isEqualByComparingTo("45");
        assertThat(after.get("lines").get(0).get("returnableQuantity").decimalValue()).isEqualByComparingTo("1");

        // A credit note against a credit sale reduces what the customer owes.
        UUID customer = customer(owner, "Credit Note Customer", 500, null);
        Map<String, Object> body = sale(List.of(line(p, batch, 4, 0)), List.of(pay("CREDIT", 180)));
        body.put("customerId", customer);
        JsonNode credit = sold(owner, body);
        dataOf(postAs(owner.cookie(), owner.orgId(), owner.storeId(), SALES_RETURNS,
                Map.of("invoiceId", credit.get("id").asText(), "refundMode", "CREDIT_NOTE",
                        "lines", List.of(Map.of("invoiceLineId", credit.get("lines").get(0).get("id").asText(), "quantity", 2))))
                .andExpect(status().isCreated()));
        assertThat(customerBalance(customer)).isEqualByComparingTo("90");
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), SALES + "/" + credit.get("id").asText())
                .andExpect(jsonPath("$.data.outstanding", is(90.0)));

        // Past the window.
        jdbc.update("UPDATE sales_invoices SET invoice_date = ? WHERE id = ?::uuid", LocalDate.now().minusDays(31),
                cash.get("id").asText());
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), SALES_RETURNS, Map.of("invoiceId", cash.get("id").asText(),
                "refundMode", "CASH", "lines", List.of(Map.of("invoiceLineId", lineId, "quantity", 1))))
                .andExpect(jsonPath("$.error.code", is("RETURN_WINDOW_PASSED")));

        // A billing operator can't take returns.
        Cookie operator = storeMemberWithRole(owner, owner.storeId(), "BILLING_OPERATOR", "noreturn");
        postAs(operator, owner.orgId(), owner.storeId(), SALES_RETURNS, Map.of("invoiceId", credit.get("id").asText(),
                "refundMode", "CASH", "lines", List.of(Map.of("invoiceLineId", credit.get("lines").get(0).get("id").asText(), "quantity", 1))))
                .andExpect(status().isForbidden());
    }

    @Test
    void receiptsSettleCreditSalesAndTheLedgerRuns() throws Exception {
        Owner owner = registerOwner("Receipt Pharma");
        UUID p = product(owner, "Receipt Product");
        UUID batch = openingStock(owner, owner.storeId(), p, "RC1", LocalDate.now().plusYears(1), 10, 30);
        Map<String, Object> c = new HashMap<>();
        c.put("name", "Ledger Customer");
        c.put("creditLimit", 1000);
        c.put("openingBalance", 200);
        UUID customer = UUID.fromString(dataOf(doPost(owner, "/api/v1/customers", c).andExpect(status().isCreated())).get("id").asText());
        Map<String, Object> body = sale(List.of(line(p, batch, 2, 0)), List.of(pay("CREDIT", 90)));
        body.put("customerId", customer);
        JsonNode inv = sold(owner, body);

        Map<String, Object> noRef = new HashMap<>(Map.of("customerId", customer, "mode", "UPI", "amount", 50));
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), RECEIPTS, noRef)
                .andExpect(jsonPath("$.error.code", is("REFERENCE_REQUIRED")));
        postAs(owner.cookie(), owner.orgId(), owner.storeId(), RECEIPTS, Map.of("customerId", customer, "mode", "CASH",
                "amount", 100, "allocations", List.of(Map.of("invoiceId", inv.get("id").asText(), "amount", 95))))
                .andExpect(jsonPath("$.error.code", is("ALLOCATION_EXCEEDS_OUTSTANDING")));

        JsonNode receipt = dataOf(postAs(owner.cookie(), owner.orgId(), owner.storeId(), RECEIPTS, Map.of("customerId", customer,
                "mode", "CASH", "amount", 150, "allocations", List.of(Map.of("invoiceId", inv.get("id").asText(), "amount", 90))))
                .andExpect(status().isCreated()));
        assertThat(receipt.get("receiptNo").asText()).startsWith("RCT/");
        assertThat(receipt.get("unallocatedAmount").decimalValue()).isEqualByComparingTo("60");

        JsonNode ledger = dataOf(getAs(owner.cookie(), owner.orgId(), null, "/api/v1/customers/" + customer + "/ledger"));
        assertThat(ledger.get("openingBalance").decimalValue()).isEqualByComparingTo("200");
        assertThat(ledger.get("closingBalance").decimalValue()).isEqualByComparingTo("140"); // 200 + 90 - 150
        assertThat(ledger.get("outstandingInvoices").size()).isEqualTo(0);

        dataOf(postAs(owner.cookie(), owner.orgId(), owner.storeId(), RECEIPTS + "/" + receipt.get("id").asText() + "/cancel",
                Map.of("version", receipt.get("version").asLong(), "reason", "Counted twice")).andExpect(status().isOk()));
        assertThat(customerBalance(customer)).isEqualByComparingTo("290");
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), SALES + "?credit=true")
                .andExpect(jsonPath("$.data.totalItems", is(1)));
        assertThatThrownBy(() -> jdbc.update("DELETE FROM customer_ledger_entries WHERE customer_id = ?", customer))
                .hasMessageContaining("append-only");
    }

    @Test
    void isolationRolesAndReadOnly() throws Exception {
        Owner owner = registerOwner("Sales Access Pharma");
        Owner other = registerOwner("Sales Other Pharma");
        UUID p = product(owner, "Access Product");
        UUID batch = openingStock(owner, owner.storeId(), p, "AC1", LocalDate.now().plusYears(1), 10, 30);
        JsonNode inv = sold(owner, sale(List.of(line(p, batch, 1, 0)), List.of(pay("CASH", 45))));

        getAs(other.cookie(), other.orgId(), other.storeId(), SALES + "/" + inv.get("id").asText()).andExpect(status().isNotFound());
        postAs(other.cookie(), other.orgId(), other.storeId(), SALES, sale(List.of(line(p, batch, 1, 0)), List.of(pay("CASH", 45))))
                .andExpect(status().isBadRequest());

        Cookie accountant = orgMemberWithRole(owner, "ACCOUNTANT", "sacct");
        getAs(accountant, owner.orgId(), null, SALES).andExpect(status().isOk());
        postAs(accountant, owner.orgId(), owner.storeId(), SALES, sale(List.of(line(p, batch, 1, 0)), List.of(pay("CASH", 45))))
                .andExpect(status().isForbidden());

        endSubscription(owner.orgId());
        getAs(owner.cookie(), owner.orgId(), owner.storeId(), SALES).andExpect(status().isOk());
        sell(owner.cookie(), owner, sale(List.of(line(p, batch, 1, 0)), List.of(pay("CASH", 45))))
                .andExpect(jsonPath("$.error.code", is("SUBSCRIPTION_ENDED")));
    }
}
