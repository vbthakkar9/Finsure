package com.finsure.reporting;

import com.finsure.reporting.ReportModel.Column;
import com.finsure.reporting.ReportModel.ColumnType;
import com.finsure.reporting.ReportModel.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Runs report SQL: count, column totals, one page, or all rows streamed in fetch-size chunks. */
@Component
public class ReportEngine {

    private final NamedParameterJdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate streaming;

    public ReportEngine(DataSource dataSource) {
        this.jdbc = new NamedParameterJdbcTemplate(dataSource);
        JdbcTemplate plain = new JdbcTemplate(dataSource);
        plain.setFetchSize(1000);
        this.streaming = new NamedParameterJdbcTemplate(plain);
    }

    public long count(Query q) {
        Long n = jdbc.queryForObject("SELECT count(*) FROM (" + q.sql() + ") r", source(q), Long.class);
        return n == null ? 0 : n;
    }

    public Map<String, BigDecimal> totals(Query q, List<Column> columns) {
        List<Column> summed = columns.stream().filter(Column::total).toList();
        Map<String, BigDecimal> totals = new LinkedHashMap<>();
        if (summed.isEmpty()) {
            return totals;
        }
        StringBuilder sql = new StringBuilder("SELECT ");
        for (int i = 0; i < summed.size(); i++) {
            String key = summed.get(i).key();
            sql.append(i == 0 ? "" : ", ").append("coalesce(sum(r.").append(key).append("), 0) AS ").append(key);
        }
        sql.append(" FROM (").append(q.sql()).append(") r");
        jdbc.query(sql.toString(), source(q), rs -> {
            for (Column c : summed) {
                totals.put(c.key(), rs.getBigDecimal(c.key()));
            }
        });
        return totals;
    }

    public List<Map<String, Object>> page(Query q, List<Column> columns, int offset, int limit) {
        MapSqlParameterSource params = source(q).addValue("__limit", limit).addValue("__offset", offset);
        List<Map<String, Object>> rows = new ArrayList<>();
        jdbc.query(q.sql() + " ORDER BY " + q.orderBy() + " LIMIT :__limit OFFSET :__offset", params,
                rs -> {
                    rows.add(row(rs, columns));
                });
        return rows;
    }

    /** Streams up to {@code max} rows in the report's order (call inside a transaction). */
    public int stream(Query q, List<Column> columns, int max, Consumer<Map<String, Object>> consumer) {
        int[] n = {0};
        MapSqlParameterSource params = source(q).addValue("__limit", max);
        streaming.query(q.sql() + " ORDER BY " + q.orderBy() + " LIMIT :__limit", params, rs -> {
            consumer.accept(row(rs, columns));
            n[0]++;
        });
        return n[0];
    }

    private static MapSqlParameterSource source(Query q) {
        MapSqlParameterSource s = new MapSqlParameterSource();
        q.params().forEach(s::addValue);
        return s;
    }

    private static Map<String, Object> row(ResultSet rs, List<Column> columns) throws SQLException {
        Map<String, Object> row = new LinkedHashMap<>();
        for (Column c : columns) {
            Object v = rs.getObject(c.key());
            if (v instanceof java.sql.Date d) {
                v = d.toLocalDate();
            } else if (v instanceof Timestamp t) {
                v = t.toInstant();
            } else if (v instanceof UUID u) {
                v = u.toString();
            } else if (v != null && (c.type() == ColumnType.MONEY || c.type() == ColumnType.QTY
                    || c.type() == ColumnType.NUMBER || c.type() == ColumnType.PERCENT) && !(v instanceof BigDecimal)) {
                v = new BigDecimal(v.toString());
            }
            row.put(c.key(), v);
        }
        return row;
    }
}
