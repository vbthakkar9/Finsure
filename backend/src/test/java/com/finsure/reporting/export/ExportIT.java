package com.finsure.reporting.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.pharmacy.sales.SalesTestSupport;
import jakarta.servlet.http.Cookie;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ExportIT extends SalesTestSupport {

    @Autowired
    ExportJobService jobs;

    private final String today = LocalDate.now().toString();

    private MvcResult export(Cookie cookie, Owner owner, String code, Map<String, String> params, String format)
            throws Exception {
        return postAs(cookie, owner.orgId(), owner.storeId(), "/api/v1/reports/" + code + "/export",
                Map.of("params", params, "format", format)).andReturn();
    }

    private Owner withSales(String name) throws Exception {
        Owner owner = registerOwner(name);
        UUID p = product(owner, "Export Product");
        UUID batch = openingStock(owner, owner.storeId(), p, "EX1", LocalDate.now().plusYears(1), 20, 30);
        sold(owner, sale(List.of(line(p, batch, 2, 0)), List.of(pay("CASH", 90))));
        sold(owner, sale(List.of(line(p, batch, 1, 0)), List.of(pay("CASH", 45))));
        return owner;
    }

    @Test
    void smallExportsDownloadAtOnceInEveryFormat() throws Exception {
        Owner owner = withSales("Export Formats Pharma");
        Map<String, String> period = Map.of("from", today, "to", today);

        MvcResult csv = export(owner.cookie(), owner, "SALES_REGISTER", period, "CSV");
        assertThat(csv.getResponse().getStatus()).isEqualTo(200);
        assertThat(csv.getResponse().getHeader("Content-Disposition")).contains("sales-register-gst_" + today);
        String text = new String(csv.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(text).startsWith("﻿Bill,Date,Store");
        assertThat(text.lines().count()).isEqualTo(4); // header, 2 bills, totals
        assertThat(text.lines().reduce((a, b) -> b).orElseThrow()).startsWith("Total,").contains("135.00");

        MvcResult xlsx = export(owner.cookie(), owner, "SALES_REGISTER", period, "XLSX");
        assertThat(xlsx.getResponse().getContentType()).contains("spreadsheetml");
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(xlsx.getResponse().getContentAsByteArray()))) {
            Sheet sheet = wb.getSheetAt(0);
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("Sales register (GST)");
            Row total = sheet.getRow(sheet.getLastRowNum());
            assertThat(total.getCell(0).getStringCellValue()).isEqualTo("Total");
            int netColumn = 12;
            assertThat(total.getCell(netColumn).getNumericCellValue()).isEqualTo(135.0);
        }

        MvcResult pdf = export(owner.cookie(), owner, "SALES_SUMMARY", period, "PDF");
        assertThat(pdf.getResponse().getContentType()).isEqualTo("application/pdf");
        assertThat(new String(pdf.getResponse().getContentAsByteArray(), 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");

        // A billing operator may view sales but not export.
        Cookie operator = storeMemberWithRole(owner, owner.storeId(), "BILLING_OPERATOR", "noexp");
        assertThat(export(operator, owner, "SALES_REGISTER", period, "CSV").getResponse().getStatus()).isEqualTo(403);

        // Exports keep working read-only after the subscription ends.
        endSubscription(owner.orgId());
        assertThat(export(owner.cookie(), owner, "SALES_REGISTER", period, "CSV").getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void largeExportsRunAsJobsForTheirCreatorOnly() throws Exception {
        Owner owner = withSales("Export Jobs Pharma");
        setConfig(owner, "ORGANIZATION", owner.orgId(), "reports.direct_download_max_rows", 100);
        UUID p = jdbc.queryForObject("SELECT id FROM products WHERE organization_id = ? LIMIT 1", UUID.class, owner.orgId());
        UUID tenant = tenantOf(owner.orgId());
        for (int i = 0; i < 120; i++) {
            jdbc.update("""
                    INSERT INTO stock_batches (tenant_id, organization_id, store_id, product_id, batch_no, expiry_date, mrp,
                        cost_price, selling_price, quantity_received, quantity_available, source_type)
                    VALUES (?, ?, ?, ?, ?, ?, 50, 30, 45, 1, 1, 'OPENING')""",
                    tenant, owner.orgId(), owner.storeId(), p, "BULK" + i, LocalDate.now().plusYears(2));
        }

        MvcResult queued = export(owner.cookie(), owner, "BATCH_STOCK", Map.of(), "XLSX");
        assertThat(queued.getResponse().getStatus()).isEqualTo(202);
        JsonNode job = data(queued);
        assertThat(job.get("status").asText()).isIn("PENDING", "RUNNING", "COMPLETED");
        String id = job.get("id").asText();

        JsonNode done = null;
        for (int i = 0; i < 100; i++) {
            done = dataOf(getAs(owner.cookie(), owner.orgId(), null, "/api/v1/export-jobs/" + id));
            if ("COMPLETED".equals(done.get("status").asText()) || "FAILED".equals(done.get("status").asText())) {
                break;
            }
            Thread.sleep(100);
        }
        assertThat(done.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(done.get("rowCount").asInt()).isEqualTo(121);
        assertThat(done.get("expiresAt").isNull()).isFalse();
        getAs(owner.cookie(), owner.orgId(), null, "/api/v1/export-jobs")
                .andExpect(jsonPath("$.data[0].id", is(id)));

        MvcResult file = mvc.perform(withContext(get("/api/v1/export-jobs/" + id + "/download"), owner.cookie(),
                owner.orgId(), null)).andExpect(status().isOk()).andReturn();
        byte[] bytes = file.getResponse().getContentAsByteArray();
        assertThat(new String(bytes, 0, 2, StandardCharsets.ISO_8859_1)).isEqualTo("PK"); // xlsx is a zip
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            assertThat(wb.getSheetAt(0).getLastRowNum()).isGreaterThan(120);
        }
        assertThat(jdbc.queryForObject("SELECT checksum_sha256 FROM attachments WHERE owner_entity_id = ?::uuid",
                String.class, id)).hasSize(64);

        // Not for anyone else.
        Cookie colleague = orgMemberWithRole(owner, "ORG_ADMIN", "colleague");
        mvc.perform(withContext(get("/api/v1/export-jobs/" + id + "/download"), colleague, owner.orgId(), null))
                .andExpect(status().isNotFound());
        Owner other = registerOwner("Other Export Pharma");
        mvc.perform(withContext(get("/api/v1/export-jobs/" + id), other.cookie(), other.orgId(), null))
                .andExpect(status().isNotFound());

        // After the retention period the file is removed and the job expires.
        assertThat(jobs.cleanup(Instant.now().plus(8, ChronoUnit.DAYS))).isGreaterThanOrEqualTo(1);
        getAs(owner.cookie(), owner.orgId(), null, "/api/v1/export-jobs/" + id)
                .andExpect(jsonPath("$.data.status", is("EXPIRED")));
        mvc.perform(withContext(get("/api/v1/export-jobs/" + id + "/download"), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isConflict());

        // PDF under its 5,000-row limit also becomes a job when over the direct-download limit.
        assertThat(export(owner.cookie(), owner, "BATCH_STOCK", Map.of(), "PDF").getResponse().getStatus()).isEqualTo(202);
    }

    @Test
    void writerFormatsIndianAmounts() {
        assertThat(ExportFormat.indian(new java.math.BigDecimal("1234567.5"))).isEqualTo("12,34,567.50");
        assertThat(ExportFormat.indian(new java.math.BigDecimal("999"))).isEqualTo("999.00");
        assertThat(ExportFormat.indian(new java.math.BigDecimal("-100000"))).isEqualTo("-1,00,000.00");
        assertThat(CsvReportWriter.escape("=HYPERLINK(\"x\")")).isEqualTo("\"'=HYPERLINK(\"\"x\"\")\"");
        assertThat(CsvReportWriter.escape("-12.5")).isEqualTo("-12.5");
    }
}
