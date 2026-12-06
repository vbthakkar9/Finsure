package com.finsure.pharmacy.reports;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.pharmacy.sales.SalesTestSupport;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BusinessDashboardIT extends SalesTestSupport {

    private static final String URL = "/api/v1/dashboard/business";

    @Test
    void dashboardShowsTheBusinessByPermission() throws Exception {
        Owner owner = registerOwner("Dashboard Pharma");
        UUID second = createStore(owner, "Dashboard Pharma Surat");
        UUID p = product(owner, "Dashboard Product");
        UUID batch = openingStock(owner, owner.storeId(), p, "DB1", LocalDate.now().plusYears(1), 20, 30);
        UUID near = openingStock(owner, owner.storeId(), p, "DB2", LocalDate.now().plusDays(20), 2, 30);
        openingStock(owner, second, p, "DB3", LocalDate.now().plusYears(1), 5, 30);
        UUID customer = customer(owner, "Dashboard Customer", 500, null);
        Map<String, Object> credit = sale(List.of(line(p, near, 2, 0)), List.of(pay("CREDIT", 90)));
        credit.put("customerId", customer);
        sold(owner, credit);
        sold(owner, sale(List.of(line(p, batch, 1, 0)), List.of(pay("CASH", 45))));
        UUID supplier = supplier(owner, "Dashboard Supplier", "24", 0);
        postedInvoice(owner, invoice(supplier, "DB-1", List.of(invLine(p, "DB4", 10, 0, 30, 0)))); // 315 due in 30 days
        Map<String, Object> s = new HashMap<>(Map.of("active", true, "minStock", 100, "reorderLevel", 100));
        putAs(owner.cookie(), owner.orgId(), null, "/api/v1/products/" + p + "/store-settings/" + owner.storeId(), s)
                .andExpect(status().isOk());

        JsonNode store = dataOf(getAs(owner.cookie(), owner.orgId(), owner.storeId(), URL).andExpect(status().isOk()));
        assertThat(store.get("consolidated").asBoolean()).isFalse();
        JsonNode sales = store.get("sales");
        assertThat(sales.get("todayNet").decimalValue()).isEqualByComparingTo("135");
        assertThat(sales.get("todayBills").asInt()).isEqualTo(2);
        assertThat(sales.get("monthAverageBill").decimalValue()).isEqualByComparingTo("67.50");
        assertThat(sales.get("monthMargin").decimalValue()).isEqualByComparingTo("38.57"); // 128.57 - 3 x 30
        assertThat(sales.get("trend").size()).isEqualTo(30);
        assertThat(sales.get("paymentModes").size()).isEqualTo(2);
        assertThat(sales.get("topProducts").get(0).get("label").asText()).startsWith("Dashboard Product");
        JsonNode stock = store.get("stock");
        assertThat(stock.get("value").decimalValue()).isEqualByComparingTo("870"); // (19 + 10) x 30
        assertThat(stock.get("nearExpiryBatches").asInt()).isZero(); // DB2 sold out
        assertThat(stock.get("lowStock").asInt()).isEqualTo(1);
        assertThat(store.get("receivables").get("outstanding").decimalValue()).isEqualByComparingTo("90");
        assertThat(store.get("payables").get("outstanding").decimalValue()).isEqualByComparingTo("315");
        assertThat(store.get("payables").get("overdue").decimalValue()).isEqualByComparingTo("0");
        assertThat(store.get("pending").get("reorder").asInt()).isEqualTo(1);

        // Consolidated across both stores, with a row per store.
        JsonNode org = dataOf(getAs(owner.cookie(), owner.orgId(), null, URL));
        assertThat(org.get("consolidated").asBoolean()).isTrue();
        assertThat(org.get("stores").size()).isEqualTo(2);
        assertThat(org.get("stock").get("value").decimalValue()).isEqualByComparingTo("1020"); // + 5 x 30

        // A billing operator sees sales and receivables, but no costs, margin or payables.
        Cookie operator = storeMemberWithRole(owner, owner.storeId(), "BILLING_OPERATOR", "dash");
        JsonNode limited = dataOf(getAs(operator, owner.orgId(), owner.storeId(), URL).andExpect(status().isOk()));
        assertThat(limited.get("sales").get("monthMargin").isNull()).isTrue();
        assertThat(limited.get("stock").get("value").isNull()).isTrue();
        assertThat(limited.get("payables").isNull()).isTrue();
        assertThat(limited.get("receivables").get("outstanding").decimalValue()).isEqualByComparingTo("90");
        assertThat(limited.get("pending").get("stockApprovals").asInt()).isZero();
    }
}
