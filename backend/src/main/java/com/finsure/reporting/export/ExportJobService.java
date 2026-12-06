package com.finsure.reporting.export;

import com.finsure.common.exception.BusinessException;
import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import com.finsure.security.principal.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * "My exports": a user's export jobs, their download (creator only), cancelling a pending job,
 * deleting files after {@code reports.export_retention_days}, and failing jobs that a restart
 * interrupted (the queue lives in memory).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExportJobService {

    private final JdbcTemplate jdbc;
    private final FileStorage storage;
    private final ConfigurationService configurationService;

    public record JobDto(UUID id, String reportCode, String title, String format, String status, Integer rowCount,
                         Long sizeBytes, String fileName, String errorMessage, Instant createdAt, Instant completedAt,
                         Instant expiresAt) {
    }

    public record Download(InputStream stream, String fileName, String contentType, long size) {
    }

    @Transactional(readOnly = true)
    public List<JobDto> mine() {
        return jdbc.query(SELECT + " WHERE j.created_by = ? ORDER BY j.created_at DESC LIMIT 50",
                this::dto, SecurityUtils.currentUserId());
    }

    @Transactional(readOnly = true)
    public JobDto get(UUID id) {
        return jdbc.query(SELECT + " WHERE j.id = ? AND j.created_by = ?", this::dto, id, SecurityUtils.currentUserId())
                .stream().findFirst().orElseThrow(() -> BusinessException.notFound("Export"));
    }

    @Transactional(readOnly = true)
    public Download download(UUID id) {
        Map<String, Object> row = jdbc.queryForList("""
                        SELECT j.status, a.storage_key, a.file_name, a.content_type, a.size_bytes
                        FROM export_jobs j LEFT JOIN attachments a ON a.id = j.result_attachment_id AND a.deleted_at IS NULL
                        WHERE j.id = ? AND j.created_by = ?""", id, SecurityUtils.currentUserId())
                .stream().findFirst().orElseThrow(() -> BusinessException.notFound("Export"));
        if (!"COMPLETED".equals(row.get("status")) || row.get("storage_key") == null) {
            throw BusinessException.conflict("EXPORT_NOT_READY", "This export has no file to download");
        }
        try {
            return new Download(storage.open((String) row.get("storage_key")), (String) row.get("file_name"),
                    (String) row.get("content_type"), ((Number) row.get("size_bytes")).longValue());
        } catch (IOException e) {
            throw BusinessException.conflict("EXPORT_NOT_READY", "The file is no longer available; export again");
        }
    }

    @Transactional
    public JobDto cancel(UUID id) {
        int n = jdbc.update("""
                UPDATE export_jobs SET status = 'CANCELLED', completed_at = now(), version = version + 1
                WHERE id = ? AND created_by = ? AND status = 'PENDING'""", id, SecurityUtils.currentUserId());
        JobDto job = get(id);
        if (n == 0 && !"CANCELLED".equals(job.status())) {
            throw BusinessException.conflict("INVALID_STATUS", "Only exports that haven't started can be cancelled");
        }
        return job;
    }

    /** Jobs queued in memory are lost by a restart: mark them failed so users export again. */
    @EventListener(ApplicationReadyEvent.class)
    public void failInterrupted() {
        int n = jdbc.update("""
                UPDATE export_jobs SET status = 'FAILED', error_message = 'Interrupted by a restart; export again',
                       completed_at = now() WHERE status IN ('PENDING', 'RUNNING')""");
        if (n > 0) {
            log.info("Marked {} interrupted export job(s) as failed", n);
        }
    }

    /** Deletes export files older than the organization's retention period. */
    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Kolkata")
    public void cleanup() {
        cleanup(Instant.now());
    }

    int cleanup(Instant now) {
        Map<UUID, Integer> retention = new HashMap<>();
        List<Map<String, Object>> jobs = jdbc.queryForList("""
                SELECT j.id, j.organization_id, j.completed_at, a.id AS attachment_id, a.storage_key
                FROM export_jobs j LEFT JOIN attachments a ON a.id = j.result_attachment_id
                WHERE j.status = 'COMPLETED' AND j.completed_at < ?""", Timestamp.from(now.minus(1, ChronoUnit.DAYS)));
        int expired = 0;
        for (Map<String, Object> job : jobs) {
            UUID org = (UUID) job.get("organization_id");
            int days = retention.computeIfAbsent(org, o -> configurationService.getInt("reports.export_retention_days",
                    new ConfigChain(null, null, o)));
            Instant completed = ((Timestamp) job.get("completed_at")).toInstant();
            if (completed.plus(days, ChronoUnit.DAYS).isAfter(now)) {
                continue;
            }
            try {
                if (job.get("storage_key") != null) {
                    storage.delete((String) job.get("storage_key"));
                }
            } catch (IOException e) {
                log.warn("Could not delete export file {}", job.get("storage_key"), e);
                continue;
            }
            if (job.get("attachment_id") != null) {
                jdbc.update("UPDATE attachments SET deleted_at = now() WHERE id = ?", job.get("attachment_id"));
            }
            jdbc.update("UPDATE export_jobs SET status = 'EXPIRED', version = version + 1 WHERE id = ?", job.get("id"));
            expired++;
        }
        return expired;
    }

    private static final String SELECT = """
            SELECT j.id, j.job_type, j.title, j.format, j.status, j.row_count, j.size_bytes, j.file_name,
                   j.error_message, j.created_at, j.completed_at, j.organization_id
            FROM export_jobs j""";

    private JobDto dto(ResultSet rs, int i) throws SQLException {
        Timestamp completed = rs.getTimestamp("completed_at");
        Instant expires = null;
        if (completed != null && "COMPLETED".equals(rs.getString("status"))) {
            int days = configurationService.getInt("reports.export_retention_days",
                    new ConfigChain(null, null, rs.getObject("organization_id", UUID.class)));
            expires = completed.toInstant().plus(days, ChronoUnit.DAYS);
        }
        Number size = (Number) rs.getObject("size_bytes");
        Number rows = (Number) rs.getObject("row_count");
        return new JobDto(rs.getObject("id", UUID.class), rs.getString("job_type"), rs.getString("title"),
                rs.getString("format"), rs.getString("status"), rows == null ? null : rows.intValue(),
                size == null ? null : size.longValue(), rs.getString("file_name"), rs.getString("error_message"),
                rs.getTimestamp("created_at").toInstant(), completed == null ? null : completed.toInstant(), expires);
    }

}
