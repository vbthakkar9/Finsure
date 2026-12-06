package com.finsure.reporting.export;

import com.finsure.reporting.ReportModel.Column;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Writes a report as rows arrive: header, rows, then the totals row. */
public interface ReportWriter extends AutoCloseable {

    /** Title block of every export: what, for which filters, by whom and when. */
    record Meta(String title, List<String> filters, String generatedBy, Instant generatedAt, String timeZone) {
    }

    void begin(Meta meta, List<Column> columns) throws IOException;

    void row(Map<String, Object> row) throws IOException;

    void end(Map<String, BigDecimal> totals) throws IOException;

    @Override
    void close() throws IOException;

    enum Format {
        XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        PDF("pdf", "application/pdf"),
        CSV("csv", "text/csv; charset=UTF-8");

        public final String extension;
        public final String contentType;

        Format(String extension, String contentType) {
            this.extension = extension;
            this.contentType = contentType;
        }

        public ReportWriter open(OutputStream out) {
            return switch (this) {
                case XLSX -> new XlsxReportWriter(out);
                case PDF -> new PdfReportWriter(out);
                case CSV -> new CsvReportWriter(out);
            };
        }
    }
}
