package com.finsure.pharmacy;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Bulk product creation from an Excel sheet: preview, all-or-nothing import, matching and limits. */
class ProductImportIT extends PharmacyTestSupport {

    private static final String[] HEADERS = {"Name *", "Generic name", "Manufacturer", "Category", "Product type *",
            "Dosage form", "Strength", "Pack unit *", "Base unit *", "Units per pack *", "Allow loose sale",
            "HSN code *", "Tax category *", "MRP *", "Selling price *", "Schedule", "Barcode"};

    /** A valid row matching {@link #HEADERS}: a strip of 10 tablets, MRP 50, selling price 45. */
    private static Map<String, Object> row(String name) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("Name *", name);
        r.put("Generic name", "Paracetamol");
        r.put("Product type *", "medicine");
        r.put("Dosage form", "Tablet");
        r.put("Strength", "500 mg");
        r.put("Pack unit *", "STRIP");
        r.put("Base unit *", "tab");
        r.put("Units per pack *", 10);
        r.put("Allow loose sale", "Yes");
        r.put("HSN code *", 30049099);
        r.put("Tax category *", "GST5");
        r.put("MRP *", 50);
        r.put("Selling price *", 45.5);
        return r;
    }

    private static byte[] workbook(String[] headers, List<Map<String, Object>> rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Products");
            Row h = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                h.createCell(i).setCellValue(headers[i]);
            }
            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r + 1);
                for (int i = 0; i < headers.length; i++) {
                    Object v = rows.get(r).get(headers[i]);
                    if (v instanceof Number n) {
                        row.createCell(i).setCellValue(n.doubleValue());
                    } else if (v != null) {
                        row.createCell(i).setCellValue(v.toString());
                    }
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private ResultActions upload(Cookie cookie, UUID orgId, UUID storeId, byte[] content, String fileName,
                                 boolean dryRun) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", fileName,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", content);
        return mvc.perform(withContext(multipart("/api/v1/products/import").file(file)
                .param("dryRun", String.valueOf(dryRun)), cookie, orgId, storeId));
    }

    private JsonNode upload(Owner owner, List<Map<String, Object>> rows, boolean dryRun) throws Exception {
        return dataOf(upload(owner.cookie(), owner.orgId(), null, workbook(HEADERS, rows), "products.xlsx", dryRun)
                .andExpect(status().isOk()));
    }

    private int productCount(Owner owner) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM products WHERE organization_id = ?", Integer.class,
                owner.orgId());
        return n == null ? 0 : n;
    }

    @Test
    void previewsWithoutCreatingThenImportsAllRows() throws Exception {
        Owner owner = registerOwner("Import Pharma");
        createManufacturer(owner, "Cipla Ltd");
        Map<String, Object> first = row("Crocin 500");
        first.put("Manufacturer", "cipla ltd");
        first.put("Barcode", 8901030865275L);
        Map<String, Object> second = row("Azee 500");
        second.put("Schedule", "h");
        List<Map<String, Object>> rows = List.of(first, second);

        JsonNode preview = upload(owner, rows, true);
        assertThat(preview.get("totalRows").asInt()).isEqualTo(2);
        assertThat(preview.get("validRows").asInt()).isEqualTo(2);
        assertThat(preview.get("errors").size()).isZero();
        assertThat(preview.get("imported").asBoolean()).isFalse();
        assertThat(productCount(owner)).isZero();

        JsonNode result = upload(owner, rows, false);
        assertThat(result.get("imported").asBoolean()).isTrue();
        assertThat(result.get("createdCount").asInt()).isEqualTo(2);
        assertThat(productCount(owner)).isEqualTo(2);

        // The preview consumed no codes; numeric HSN and barcode cells were read as plain digits.
        JsonNode crocin = dataOf(doGet(owner, "/api/v1/products/lookup?barcode=8901030865275").andExpect(status().isOk()));
        assertThat(crocin.get("code").asText()).isEqualTo("PRD00001");
        assertThat(crocin.get("hsnCode").asText()).isEqualTo("30049099");
        assertThat(crocin.get("manufacturerName").asText()).isEqualTo("Cipla Ltd");
        assertThat(crocin.get("sellingPrice").decimalValue()).isEqualByComparingTo("45.5");
        assertThat(crocin.get("allowLooseSale").asBoolean()).isTrue();
        JsonNode azee = dataOf(doGet(owner, "/api/v1/products?q=azee")).get("items").get(0);
        assertThat(azee.get("schedule").asText()).isEqualTo("H");
        assertThat(azee.get("prescriptionRequired").asBoolean()).isTrue();

        Integer audits = jdbc.queryForObject(
                "SELECT count(*) FROM audit_logs WHERE organization_id = ? AND action = 'PRODUCTS_IMPORTED'",
                Integer.class, owner.orgId());
        assertThat(audits).isEqualTo(1);
    }

    @Test
    void createsNothingWhenAnyRowIsInvalidAndReportsEveryProblem() throws Exception {
        Owner owner = registerOwner("Bad Rows Pharma");
        Map<String, Object> aboveMrp = row("Above MRP");
        aboveMrp.put("Selling price *", 60);
        Map<String, Object> unknownMaker = row("Unknown Maker");
        unknownMaker.put("Manufacturer", "Nobody Pharma");
        Map<String, Object> noName = row(null);
        Map<String, Object> badNumber = row("Bad Number");
        badNumber.put("MRP *", "fifty");
        List<Map<String, Object>> rows = List.of(row("Good One"), aboveMrp, unknownMaker, noName, badNumber);

        JsonNode result = upload(owner, rows, false);
        assertThat(result.get("imported").asBoolean()).isFalse();
        assertThat(result.get("createdCount").asInt()).isZero();
        assertThat(result.get("totalRows").asInt()).isEqualTo(5);
        assertThat(result.get("validRows").asInt()).isEqualTo(1);
        assertThat(productCount(owner)).isZero();

        List<String> errors = new ArrayList<>();
        result.get("errors").forEach(e -> errors.add(e.get("row").asInt() + "|" + e.get("column").asText()));
        assertThat(errors).containsExactly("3|Selling price", "4|Manufacturer", "5|Name", "6|MRP");
        assertThat(result.get("errors").get(1).get("message").asText()).contains("Nobody Pharma");
    }

    @Test
    void reportsExistingCodesAndDuplicatesWithinTheFile() throws Exception {
        Owner owner = registerOwner("Duplicate Import Pharma");
        Map<String, Object> existing = productRequest(owner, "Existing");
        existing.put("code", "EX-1");
        createProduct(owner, existing);

        String[] headers = {"Code", "Name", "Product type", "Pack unit", "Base unit", "Units per pack", "HSN code",
                "Tax category", "MRP", "Selling price", "Barcode"};
        Map<String, Object> clash = row("Clash");
        clash.put("Code", "ex-1");
        Map<String, Object> a = row("Twin");
        a.put("Barcode", "8901030865275");
        Map<String, Object> b = row("Twin");
        Map<String, Object> c = row("Other");
        c.put("Barcode", "8901030865275");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> r : List.of(clash, a, b, c)) {
            Map<String, Object> mapped = new LinkedHashMap<>();
            r.forEach((k, v) -> mapped.put(k.replace(" *", ""), v));
            rows.add(mapped);
        }
        // Headers without '*', in another order and case, are accepted.
        JsonNode result = dataOf(upload(owner.cookie(), owner.orgId(), null, workbook(headers, rows), "dups.XLSX", true)
                .andExpect(status().isOk()));
        List<String> codes = new ArrayList<>();
        result.get("errors").forEach(e -> codes.add(e.get("row").asInt() + "|" + e.get("column").asText()));
        assertThat(codes).containsExactly("2|Code", "4|Name", "5|Barcode");
        assertThat(productCount(owner)).isEqualTo(1);
    }

    @Test
    void rejectsUnreadableFilesMissingColumnsAndTooManyRows() throws Exception {
        Owner owner = registerOwner("Reject Pharma");
        upload(owner.cookie(), owner.orgId(), null, "a,b\n1,2".getBytes(), "products.csv", true)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("INVALID_IMPORT_FILE")));
        upload(owner.cookie(), owner.orgId(), null, "not a workbook".getBytes(), "products.xlsx", true)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("INVALID_IMPORT_FILE")));
        upload(owner.cookie(), owner.orgId(), null, workbook(new String[]{"Name", "MRP"}, List.of(Map.of("Name", "X"))),
                "products.xlsx", true)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message", org.hamcrest.Matchers.containsString("Pack unit")));
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i <= 1000; i++) {
            many.add(row("P" + i));
        }
        upload(owner.cookie(), owner.orgId(), null, workbook(HEADERS, many), "products.xlsx", true)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("IMPORT_TOO_MANY_ROWS")));
    }

    @Test
    void templateListsTheOrganizationsValuesAndRequiresManagePermission() throws Exception {
        Owner owner = registerOwner("Template Pharma");
        createManufacturer(owner, "Sun Pharma");
        MvcResult res = doGet(owner, "/api/v1/products/import/template").andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("product-import-template.xlsx")))
                .andReturn();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(res.getResponse().getContentAsByteArray()))) {
            assertThat(wb.getSheet("Products").getRow(0).getCell(1).getStringCellValue()).isEqualTo("Name *");
            Sheet lists = wb.getSheet("Lists");
            List<String> units = new ArrayList<>();
            List<String> makers = new ArrayList<>();
            for (int i = 1; i <= lists.getLastRowNum(); i++) {
                Row r = lists.getRow(i);
                if (r.getCell(0) != null) units.add(r.getCell(0).getStringCellValue());
                if (r.getCell(2) != null) makers.add(r.getCell(2).getStringCellValue());
            }
            assertThat(units).anyMatch(u -> u.startsWith("STRIP"));
            assertThat(makers).contains("Sun Pharma");

            // The template itself is a valid import file (its example row).
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            JsonNode preview = dataOf(upload(owner.cookie(), owner.orgId(), null, out.toByteArray(), "t.xlsx", true)
                    .andExpect(status().isOk()));
            assertThat(preview.get("errors").size()).isZero();
            assertThat(preview.get("validRows").asInt()).isEqualTo(1);
        }

        Cookie operator = storeMemberWithRole(owner, owner.storeId(), "BILLING_OPERATOR", "import-operator");
        upload(operator, owner.orgId(), owner.storeId(), workbook(HEADERS, List.of(row("X"))), "p.xlsx", true)
                .andExpect(status().isForbidden());
        getAs(operator, owner.orgId(), owner.storeId(), "/api/v1/products/import/template")
                .andExpect(status().isForbidden());
    }
}
