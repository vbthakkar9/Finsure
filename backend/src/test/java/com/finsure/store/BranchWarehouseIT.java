package com.finsure.store;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 2: editing and deactivating optional branches and warehouses. */
class BranchWarehouseIT extends AbstractIntegrationTest {

    @Test
    void branchesCanBeEditedDeactivatedAndReactivated() throws Exception {
        Owner owner = registerOwner("Branch Edit Pharma");
        String base = "/api/v1/stores/" + owner.storeId() + "/branches";
        UUID a = id(mvc.perform(withContext(post(base), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "B1", "name", "Satellite"))))
                .andExpect(status().isCreated()).andReturn());
        mvc.perform(withContext(post(base), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "B2", "name", "Kiosk"))))
                .andExpect(status().isCreated());

        mvc.perform(withContext(put(base + "/" + a), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "b1", "name", "Satellite East", "city", "Rajkot"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name", is("Satellite East")))
                .andExpect(jsonPath("$.data.city", is("Rajkot")));
        mvc.perform(withContext(put(base + "/" + a), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "B2", "name", "Clash"))))
                .andExpect(status().isConflict());

        mvc.perform(withContext(post(base + "/" + a + "/deactivate"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status", is("INACTIVE")));
        mvc.perform(withContext(post(base + "/" + a + "/activate"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status", is("ACTIVE")));
    }

    @Test
    void warehousesDefaultRulesAndIsolation() throws Exception {
        Owner owner = registerOwner("Warehouse Edit Pharma");
        Owner other = registerOwner("Warehouse Other Pharma");
        UUID store = createStore(owner, owner.companyId(), "Warehouse Store", true);
        String base = "/api/v1/stores/" + store + "/warehouses";

        JsonNode warehouses = data(mvc.perform(withContext(get(base), owner.cookie(), owner.orgId(), null, null)).andReturn());
        UUID main = UUID.fromString(warehouses.get(0).get("id").asText());
        UUID cold = id(mvc.perform(withContext(post(base), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "COLD", "name", "Cold room"))))
                .andExpect(status().isCreated()).andReturn());

        // The default warehouse cannot be deactivated until another one is the default.
        mvc.perform(withContext(post(base + "/" + main + "/deactivate"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("WAREHOUSE_DEFAULT")));
        mvc.perform(withContext(post(base + "/" + cold + "/make-default"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.defaultWarehouse", is(true)));
        mvc.perform(withContext(post(base + "/" + main + "/deactivate"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status", is("INACTIVE")));
        mvc.perform(withContext(put(base + "/" + cold), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "COLD", "name", "Cold chain room"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name", is("Cold chain room")));

        // Another tenant cannot edit these warehouses, even through its own store path.
        mvc.perform(withContext(put(base + "/" + cold), other.cookie(), other.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "X", "name", "Hijack"))))
                .andExpect(status().isForbidden());
        mvc.perform(withContext(put("/api/v1/stores/" + other.storeId() + "/warehouses/" + cold), other.cookie(), other.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "X", "name", "Hijack"))))
                .andExpect(status().isNotFound());
    }

    private UUID id(MvcResult result) throws Exception {
        return UUID.fromString(data(result).get("id").asText());
    }
}
