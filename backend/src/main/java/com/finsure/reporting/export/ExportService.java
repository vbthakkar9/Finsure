package com.finsure.reporting.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.common.exception.BusinessException;
import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import com.finsure.reporting.ReportAccess;
import com.finsure.reporting.ReportDefinition;
import com.finsure.reporting.ReportEngine;
import com.finsure.reporting.ReportModel.Column;
import com.finsure.reporting.ReportModel.Params;
import com.finsure.reporting.ReportModel.Parameter;
import com.finsure.reporting.ReportModel.Query;
import com.finsure.reporting.ReportModel.Scope;
import com.finsure.reporting.ReportService;
import com.finsure.reporting.export.ReportWriter.Format;
import com.finsure.reporting.export.ReportWriter.Meta;
import com.finsure.security.principal.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Report exports. Up to {@code reports.direct_download_max_rows} rows the file is built in the
 * request and downloaded at once; larger exports become an export job that runs in the
 * background and is listed under My exports.
 */
@Service
@RequiredArgsConstructor
public class ExportService {

    public static final int MAX_ROWS = 200_000;
    public static final int MAX_PDF_ROWS = 5_000;

    private final ReportService reports;
    private final ReportAccess access;
    private final ReportEngine engine;
    private final ReportExporter exporter;
    private final ExportJobRunner runner;
    private final ConfigurationService configurationService;
    private final NamedParameterJdbcTemplate jdbc;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public record DirectFile(byte[] bytes, String fileName, String contentType) {
    }

    public record Outcome(DirectFile file, UUID jobId) {
    }

    @Transactional
    public Outcome export(String code, Params params, Format format) {
        ReportDefinition def = reports.definition(code);
        ReportAccess.Snapshot snapshot = access.snapshot();
        Scope scope = reports.scope(def, snapshot, params, ReportService.EXPORT_PERMISSION, 3 * 366);
        Query q = def.query(scope, params);
        long count = engine.count(q);
        if (count > MAX_ROWS) {
            throw BusinessException.badRequest("TOO_MANY_ROWS",
                    "The report has " + count + " rows; narrow the period or filters (at most " + MAX_ROWS + ")");
        }
        if (format == Format.PDF && count > MAX_PDF_ROWS) {
            throw BusinessException.badRequest("PDF_TOO_LARGE",
                    "PDF is limited to " + MAX_PDF_ROWS + " rows; export to Excel instead");
        }
        int direct = configurationService.getInt("reports.direct_download_max_rows",
                ConfigChain.of(snapshot.header().organizationLevel()));
        String fileName = ReportExporter.fileName(def, params, format);
        audit(scope, code, format, count, count <= direct ? "DIRECT" : "JOB");
        if (count <= direct) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            exporter.write(def, scope, params, format, out);
            return new Outcome(new DirectFile(out.toByteArray(), fileName, format.contentType), null);
        }
        UUID jobId = UUID.randomUUID();
        Map<String, Object> stored = new HashMap<>();
        stored.put("code", code);
        stored.put("params", params.values());
        stored.put("stores", scope.storeIds());
        stored.put("canSeeCost", scope.canSeeCost());
        stored.put("today", scope.today().toString());
        try {
            jdbc.update("""
                            INSERT INTO export_jobs (id, tenant_id, organization_id, store_id, job_type, format, status,
                                parameters, title, file_name, row_count, created_by)
                            VALUES (:id, :tenantId, :orgId, :storeId, :code, :format, 'PENDING', CAST(:params AS jsonb),
                                :title, :fileName, :rows, :userId)""",
                    new MapSqlParameterSource().addValue("id", jobId).addValue("tenantId", scope.tenantId())
                            .addValue("orgId", scope.organizationId())
                            .addValue("storeId", scope.storeIds().size() == 1 ? scope.storeIds().iterator().next() : null,
                                    java.sql.Types.OTHER)
                            .addValue("code", code).addValue("format", format.name())
                            .addValue("params", objectMapper.writeValueAsString(stored)).addValue("title", def.title())
                            .addValue("fileName", fileName).addValue("rows", (int) count)
                            .addValue("userId", scope.userId()));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                runner.start(jobId);
            }
        });
        return new Outcome(null, jobId);
    }

    private void audit(Scope scope, String code, Format format, long rows, String mode) {
        auditService.record(AuditEvent.builder().tenantId(scope.tenantId()).organizationId(scope.organizationId())
                .actorUserId(scope.userId()).category(AuditCategory.DATA).action("REPORT_EXPORTED")
                .entityType("report").details(Map.of("report", code, "format", format.name(), "rows", rows,
                        "mode", mode, "stores", scope.storeIds().size()))
                .build());
    }

    /** The current user (for job ownership checks). */
    static UUID currentUser() {
        return SecurityUtils.currentUserId();
    }

    static Set<String> formats() {
        return Set.of("XLSX", "PDF", "CSV");
    }
}
