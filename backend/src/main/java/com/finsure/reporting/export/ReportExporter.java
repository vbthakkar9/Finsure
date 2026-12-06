package com.finsure.reporting.export;

import com.finsure.reporting.ReportDefinition;
import com.finsure.reporting.ReportEngine;
import com.finsure.reporting.ReportModel.Column;
import com.finsure.reporting.ReportModel.Params;
import com.finsure.reporting.ReportModel.Parameter;
import com.finsure.reporting.ReportModel.Query;
import com.finsure.reporting.ReportModel.Scope;
import com.finsure.reporting.export.ReportWriter.Format;
import com.finsure.reporting.export.ReportWriter.Meta;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Builds an export file from a report: title block, all rows (streamed) and the totals row. */
@Component
@RequiredArgsConstructor
public class ReportExporter {

    private final ReportEngine engine;
    private final NamedParameterJdbcTemplate jdbc;

    /** Writes the whole report to the stream (call inside a transaction); returns the row count. */
    public int write(ReportDefinition def, Scope scope, Params params, Format format, OutputStream out) {
        List<Column> columns = def.columns(params, scope.canSeeCost());
        Query q = def.query(scope, params);
        Map<String, BigDecimal> totals = engine.totals(q, columns);
        try (ReportWriter writer = format.open(out)) {
            writer.begin(meta(def, scope, params), columns);
            int rows = engine.stream(q, columns, ExportService.MAX_ROWS, row -> {
                try {
                    writer.row(row);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
            writer.end(totals);
            return rows;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    Meta meta(ReportDefinition def, Scope scope, Params params) {
        DateTimeFormatter d = ExportFormat.DATE;
        List<String> filters = new ArrayList<>();
        if (def.needsPeriod() && params.from() != null && params.to() != null) {
            filters.add("Period: " + d.format(params.from()) + " to " + d.format(params.to()));
        }
        List<String> stores = jdbc.queryForList("SELECT name FROM stores WHERE id IN (:ids) ORDER BY name",
                Map.of("ids", scope.storeIds()), String.class);
        filters.add((stores.size() == 1 ? "Store: " : "Stores: ") + String.join(", ", stores));
        for (Parameter p : def.parameters()) {
            String v = params.get(p.key());
            if (v == null) {
                continue;
            }
            switch (p.type()) {
                case SELECT -> p.options().stream().filter(o -> o.value().equals(v)).findFirst()
                        .ifPresent(o -> filters.add(p.label() + ": " + o.label()));
                case NUMBER -> filters.add(p.label() + ": " + v);
                case PRODUCT -> filters.add(p.label() + ": " + name("products", v, scope));
                case SUPPLIER -> filters.add(p.label() + ": " + name("suppliers", v, scope));
                case CUSTOMER -> filters.add(p.label() + ": " + name("customers", v, scope));
                default -> {
                }
            }
        }
        String by = jdbc.query("SELECT full_name FROM user_profiles WHERE user_id = :id", Map.of("id", scope.userId()),
                rs -> rs.next() ? rs.getString(1) : "user");
        return new Meta(def.title(), filters, by, Instant.now(), "Asia/Kolkata");
    }

    private String name(String table, String id, Scope scope) {
        try {
            // table is one of three constants above, never user input
            return jdbc.query("SELECT name FROM " + table + " WHERE id = :id AND organization_id = :orgId",
                    Map.of("id", UUID.fromString(id), "orgId", scope.organizationId()),
                    rs -> rs.next() ? rs.getString(1) : id);
        } catch (IllegalArgumentException e) {
            return id;
        }
    }

    static String fileName(ReportDefinition def, Params params, Format format) {
        String base = def.title().toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        String period = def.needsPeriod() && params.from() != null && params.to() != null
                ? "_" + params.from() + "_" + params.to() : "";
        return base + period + "." + format.extension;
    }
}
