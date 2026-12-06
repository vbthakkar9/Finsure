package com.finsure.reporting;

import com.finsure.common.api.ApiResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.reporting.ReportModel.Info;
import com.finsure.reporting.ReportModel.Page;
import com.finsure.reporting.ReportModel.Params;
import com.finsure.reporting.export.ExportJobService;
import com.finsure.reporting.export.ExportJobService.JobDto;
import com.finsure.reporting.export.ExportService;
import com.finsure.reporting.export.ReportWriter.Format;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reports: the catalogue the user may run, running a report (one page with totals), exporting
 * it (a direct download, or 202 with a background job), and the user's export jobs.
 */
@Tag(name = "Reports")
@RestController
@RequiredArgsConstructor
public class ReportController {

    private final ReportService reports;
    private final ExportService exports;
    private final ExportJobService jobs;

    public record RunRequest(Map<String, String> params, Integer page, Integer size) {
    }

    public record ExportRequest(Map<String, String> params,
                                @NotBlank @Pattern(regexp = "^(XLSX|PDF|CSV)$") String format) {
    }

    @Operation(summary = "Reports the user may run in the selected context")
    @GetMapping("/api/v1/reports")
    public ApiResponse<List<Info>> catalogue() {
        return ApiResponse.ok(reports.catalogue());
    }

    @Operation(summary = "Run a report: one page of rows with the totals of all rows")
    @PostMapping("/api/v1/reports/{code}/run")
    public ApiResponse<Page> run(@PathVariable String code, @RequestBody RunRequest request) {
        return ApiResponse.ok(reports.run(code, params(request.params()),
                request.page() == null ? 0 : request.page(), request.size() == null ? 50 : request.size()));
    }

    @Operation(summary = "Export a report: the file at once (200), or a background job (202) for large reports")
    @PostMapping("/api/v1/reports/{code}/export")
    public ResponseEntity<?> export(@PathVariable String code, @Valid @RequestBody ExportRequest request) {
        ExportService.Outcome outcome = exports.export(code, params(request.params()), Format.valueOf(request.format()));
        if (outcome.file() != null) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename(outcome.file().fileName(), StandardCharsets.UTF_8).build().toString())
                    .contentType(MediaType.parseMediaType(outcome.file().contentType()))
                    .body(outcome.file().bytes());
        }
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(jobs.get(outcome.jobId())));
    }

    @GetMapping("/api/v1/export-jobs")
    public ApiResponse<List<JobDto>> myExports() {
        return ApiResponse.ok(jobs.mine());
    }

    @GetMapping("/api/v1/export-jobs/{id}")
    public ApiResponse<JobDto> exportJob(@PathVariable UUID id) {
        return ApiResponse.ok(jobs.get(id));
    }

    @PostMapping("/api/v1/export-jobs/{id}/cancel")
    public ApiResponse<JobDto> cancel(@PathVariable UUID id) {
        return ApiResponse.ok(jobs.cancel(id));
    }

    @GetMapping("/api/v1/export-jobs/{id}/download")
    public ResponseEntity<InputStreamResource> download(@PathVariable UUID id) {
        ExportJobService.Download d = jobs.download(id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(d.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(d.contentType()))
                .contentLength(d.size())
                .body(new InputStreamResource(d.stream()));
    }

    private static Params params(Map<String, String> values) {
        if (values != null && values.size() > 30) {
            throw BusinessException.badRequest("INVALID_PARAMETER", "Too many parameters");
        }
        return new Params(values == null ? Map.of() : values);
    }
}
