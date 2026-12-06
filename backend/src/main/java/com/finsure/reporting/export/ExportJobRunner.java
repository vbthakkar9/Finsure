package com.finsure.reporting.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finsure.reporting.ReportDefinition;
import com.finsure.reporting.ReportModel.Params;
import com.finsure.reporting.ReportModel.Scope;
import com.finsure.reporting.export.ReportWriter.Format;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Runs export jobs in the background: PENDING → RUNNING → COMPLETED (file stored and recorded as
 * an attachment) or FAILED. The job keeps the scope that was authorized when it was requested.
 */
@Slf4j
@Component
public class ExportJobRunner {

    private final ThreadPoolTaskExecutor executor;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate readOnly;
    private final FileStorage storage;
    private final ReportExporter exporter;
    private final List<ReportDefinition> definitions;
    private final ObjectMapper objectMapper;

    public ExportJobRunner(@Qualifier(ReportingConfig.EXPORT_EXECUTOR) ThreadPoolTaskExecutor executor,
                           JdbcTemplate jdbc, PlatformTransactionManager txManager, FileStorage storage,
                           ReportExporter exporter, @Lazy List<ReportDefinition> definitions, ObjectMapper objectMapper) {
        this.executor = executor;
        this.jdbc = jdbc;
        this.readOnly = new TransactionTemplate(txManager);
        this.readOnly.setReadOnly(true);
        this.storage = storage;
        this.exporter = exporter;
        this.definitions = definitions;
        this.objectMapper = objectMapper;
    }

    /** Queues the job; if the queue is full the job fails at once with a clear message. */
    public void start(UUID jobId) {
        try {
            executor.execute(() -> run(jobId));
        } catch (TaskRejectedException e) {
            fail(jobId, "Too many exports are being prepared; try again in a few minutes");
        }
    }

    void run(UUID jobId) {
        int claimed = jdbc.update("""
                UPDATE export_jobs SET status = 'RUNNING', started_at = now(), version = version + 1
                WHERE id = ? AND status = 'PENDING'""", jobId);
        if (claimed == 0) {
            return; // cancelled meanwhile
        }
        Path tmp = null;
        try {
            Map<String, Object> job = jdbc.queryForMap(
                    "SELECT tenant_id, organization_id, created_by, format, parameters::text AS p FROM export_jobs WHERE id = ?",
                    jobId);
            JsonNode p = objectMapper.readTree((String) job.get("p"));
            String code = p.get("code").asText();
            ReportDefinition def = definitions.stream().filter(d -> d.code().equals(code)).findFirst()
                    .orElseThrow(() -> new IllegalStateException("Unknown report " + code));
            Map<String, String> values = new HashMap<>();
            p.get("params").fields().forEachRemaining(e -> values.put(e.getKey(), e.getValue().asText()));
            Set<UUID> stores = new HashSet<>();
            p.get("stores").forEach(n -> stores.add(UUID.fromString(n.asText())));
            UUID tenantId = (UUID) job.get("tenant_id");
            UUID orgId = (UUID) job.get("organization_id");
            Scope scope = new Scope(tenantId, orgId, (UUID) job.get("created_by"), stores,
                    LocalDate.parse(p.get("today").asText()), p.get("canSeeCost").asBoolean());
            Format format = Format.valueOf((String) job.get("format"));

            tmp = Files.createTempFile("finsure-export-", "." + format.extension);
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            Path file = tmp;
            Integer rows = readOnly.execute(status -> {
                try (OutputStream out = new DigestOutputStream(Files.newOutputStream(file), sha)) {
                    return exporter.write(def, scope, new Params(values), format, out);
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
            long size = Files.size(tmp);
            String key = "exports/" + orgId + "/" + jobId + "." + format.extension;
            storage.store(key, tmp);
            tmp = null;
            String fileName = jdbc.queryForObject("SELECT file_name FROM export_jobs WHERE id = ?", String.class, jobId);
            UUID attachmentId = UUID.randomUUID();
            jdbc.update("""
                            INSERT INTO attachments (id, tenant_id, organization_id, owner_entity_type, owner_entity_id,
                                file_name, content_type, size_bytes, storage_provider, storage_key, checksum_sha256, created_by)
                            VALUES (?, ?, ?, 'export_job', ?, ?, ?, ?, ?, ?, ?, ?)""",
                    attachmentId, tenantId, orgId, jobId, fileName, format.contentType, size, FileStorage.PROVIDER, key,
                    HexFormat.of().formatHex(sha.digest()), job.get("created_by"));
            jdbc.update("""
                    UPDATE export_jobs SET status = 'COMPLETED', completed_at = now(), result_attachment_id = ?,
                           row_count = ?, size_bytes = ?, version = version + 1
                    WHERE id = ?""", attachmentId, rows, size, jobId);
        } catch (Exception e) {
            log.warn("Export job {} failed", jobId, e);
            fail(jobId, "The export could not be prepared. Try again or narrow the filters.");
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (java.io.IOException ignored) {
                    // temp file cleanup is best effort
                }
            }
        }
    }

    private void fail(UUID jobId, String message) {
        jdbc.update("""
                UPDATE export_jobs SET status = 'FAILED', error_message = ?, completed_at = now(), version = version + 1
                WHERE id = ? AND status IN ('PENDING', 'RUNNING')""", message, jobId);
    }
}
