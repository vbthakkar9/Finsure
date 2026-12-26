package com.finsure.pharmacy;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Customers and suppliers: validation, duplicates and who may change them. */
class CustomerSupplierIT extends PharmacyTestSupport {

    @Test
    void customersAreValidatedAndUniqueByMobileAndGstin() throws Exception {
        Owner owner = registerOwner("Customer Pharma");
        String pan = randomPan();
        String gstin = gstin("27", pan);

        JsonNode walkIn = dataOf(doPost(owner, "/api/v1/customers", Map.of("name", "Ramesh Patel", "mobile", "9876543210"))
                .andExpect(status().isCreated()));
        assertThat(walkIn.get("code").asText()).isEqualTo("CUS00001");
        assertThat(walkIn.get("customerType").asText()).isEqualTo("RETAIL");

        doPost(owner, "/api/v1/customers", Map.of("name", "Someone Else", "mobile", "9876543210"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("DUPLICATE_MOBILE")))
                .andExpect(jsonPath("$.error.fieldErrors[0].field", is("mobile")));
        doPost(owner, "/api/v1/customers", Map.of("name", "Bad Mobile", "mobile", "12345"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("VALIDATION_FAILED")));

        Map<String, Object> clinic = new HashMap<>(Map.of("name", "City Clinic", "customerType", "BUSINESS",
                "gstin", gstin.toLowerCase(), "creditLimit", 25000, "creditDays", 15, "openingBalance", 1200.50));
        JsonNode business = dataOf(doPost(owner, "/api/v1/customers", clinic).andExpect(status().isCreated()));
        assertThat(business.get("gstin").asText()).isEqualTo(gstin);
        assertThat(business.get("stateCode").asText()).isEqualTo("27");
        assertThat(business.get("openingBalance").decimalValue()).isEqualByComparingTo("1200.50");

        doPost(owner, "/api/v1/customers", Map.of("name", "Clinic Copy", "gstin", gstin))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("DUPLICATE_GSTIN")));
        doPost(owner, "/api/v1/customers", Map.of("name", "Wrong State", "gstin", gstin("29", randomPan()), "stateCode", "24"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("STATE_GSTIN_MISMATCH")));
        String badGstin = gstin.substring(0, 14) + (gstin.charAt(14) == 'A' ? 'B' : 'A');
        doPost(owner, "/api/v1/customers", Map.of("name", "Bad GSTIN", "gstin", badGstin))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("INVALID_GSTIN")));

        // Update keeps its own mobile; search finds by mobile.
        Map<String, Object> update = new HashMap<>(Map.of("name", "Ramesh K Patel", "mobile", "9876543210",
                "version", walkIn.get("version").asLong()));
        doPut(owner, "/api/v1/customers/" + walkIn.get("id").asText(), update).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name", is("Ramesh K Patel")));
        doGet(owner, "/api/v1/customers?q=98765").andExpect(jsonPath("$.data.totalItems", is(1)));
        doGet(owner, "/api/v1/customers?type=BUSINESS").andExpect(jsonPath("$.data.items[0].name", is("City Clinic")));
    }

    @Test
    void suppliersCarryTheGstinPanAndDefaultCreditDays() throws Exception {
        Owner owner = registerOwner("Supplier Pharma");
        String pan = randomPan();
        String gstin = gstin("24", pan);

        JsonNode supplier = dataOf(doPost(owner, "/api/v1/suppliers", Map.of("name", "Gujarat Distributors",
                "gstin", gstin, "contactPerson", "Mehul", "drugLicenseNo", "GJ-AHD-20B-1234"))
                .andExpect(status().isCreated()));
        assertThat(supplier.get("code").asText()).isEqualTo("SUP00001");
        assertThat(supplier.get("pan").asText()).isEqualTo(pan);
        assertThat(supplier.get("stateCode").asText()).isEqualTo("24");
        assertThat(supplier.get("creditDays").asInt()).isEqualTo(30); // purchase.default_credit_days

        doPost(owner, "/api/v1/suppliers", Map.of("name", "Other", "gstin", gstin("27", randomPan()), "pan", pan))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("PAN_GSTIN_MISMATCH")));
        doPost(owner, "/api/v1/suppliers", Map.of("name", "No GSTIN"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("GSTIN_REQUIRED")));
        doPost(owner, "/api/v1/suppliers", Map.of("name", "Same GSTIN", "gstin", gstin))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("DUPLICATE_GSTIN")));
        doGet(owner, "/api/v1/suppliers?q=mehul").andExpect(jsonPath("$.data.totalItems", is(1)));
    }

    @Test
    void counterStaffAddCustomersButNotSuppliersAndAccountantsOnlyRead() throws Exception {
        Owner owner = registerOwner("Party Roles Pharma");
        Cookie operator = storeMemberWithRole(owner, owner.storeId(), "BILLING_OPERATOR", "party-operator");

        postAs(operator, owner.orgId(), owner.storeId(), "/api/v1/customers", Map.of("name", "Counter Customer"))
                .andExpect(status().isCreated());
        postAs(operator, owner.orgId(), owner.storeId(), "/api/v1/suppliers", Map.of("name", "Counter Supplier"))
                .andExpect(status().isForbidden());
        getAs(operator, owner.orgId(), owner.storeId(), "/api/v1/suppliers").andExpect(status().isForbidden());

        Cookie manager = storeMemberWithRole(owner, owner.storeId(), "STORE_MANAGER", "party-manager");
        getAs(manager, owner.orgId(), owner.storeId(), "/api/v1/suppliers").andExpect(status().isOk());
        postAs(manager, owner.orgId(), owner.storeId(), "/api/v1/suppliers", Map.of("name", "Manager Supplier"))
                .andExpect(status().isForbidden());

        Cookie accountant = orgMemberWithRole(owner, "ACCOUNTANT", "party-accountant");
        getAs(accountant, owner.orgId(), null, "/api/v1/customers").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalItems", is(1)));
        postAs(accountant, owner.orgId(), null, "/api/v1/customers", Map.of("name", "Accountant Customer"))
                .andExpect(status().isForbidden());
        postAs(accountant, owner.orgId(), null, "/api/v1/products", productRequest(owner, "Accountant Product"))
                .andExpect(status().isForbidden());

        // Only the owner adds suppliers: the org admin can view them but not add them.
        Cookie admin = orgMemberWithRole(owner, "ORG_ADMIN", "party-admin");
        getAs(admin, owner.orgId(), null, "/api/v1/suppliers").andExpect(status().isOk());
        postAs(admin, owner.orgId(), null, "/api/v1/suppliers",
                Map.of("name", "Admin Supplier", "gstin", gstin("24", randomPan())))
                .andExpect(status().isForbidden());
    }
}
