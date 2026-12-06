package com.finsure.reporting.export;

import com.finsure.reporting.ReportModel.Column;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** CSV (UTF-8 with a byte order mark, so Excel shows ₹ and Indian names correctly). */
final class CsvReportWriter implements ReportWriter {

    private final Writer out;
    private List<Column> columns;

    CsvReportWriter(OutputStream stream) {
        this.out = new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8));
    }

    @Override
    public void begin(Meta meta, List<Column> columns) throws IOException {
        this.columns = columns;
        out.write('﻿');
        line(columns.stream().map(Column::label).toList());
    }

    @Override
    public void row(Map<String, Object> row) throws IOException {
        line(columns.stream().map(c -> ExportFormat.plain(row.get(c.key()), c.type())).toList());
    }

    @Override
    public void end(Map<String, BigDecimal> totals) throws IOException {
        if (totals.isEmpty()) {
            return;
        }
        List<String> cells = new java.util.ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            Column c = columns.get(i);
            BigDecimal t = totals.get(c.key());
            cells.add(t != null ? t.toPlainString() : i == 0 ? "Total" : "");
        }
        line(cells);
    }

    private void line(List<String> cells) throws IOException {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                out.write(',');
            }
            out.write(escape(cells.get(i)));
        }
        out.write("\r\n");
    }

    static String escape(String v) {
        if (v == null) {
            return "";
        }
        // Defuse spreadsheet formulas in text cells (CSV injection).
        String s = !v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0 && !v.matches("-?\\d+(\\.\\d+)?") ? "'" + v : v;
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    @Override
    public void close() throws IOException {
        out.flush();
    }
}
