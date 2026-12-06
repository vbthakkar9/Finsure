package com.finsure.reporting;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds a WHERE clause from the filters actually given, so report SQL has no
 * "(:x IS NULL OR col = :x)" catch-all predicates and Postgres can use the column indexes.
 */
public final class SqlFilter {

    private final List<String> conditions = new ArrayList<>();
    private final Map<String, Object> params = new LinkedHashMap<>();

    public SqlFilter always(String condition) {
        conditions.add(condition);
        return this;
    }

    public SqlFilter param(String name, Object value) {
        params.put(name, value);
        return this;
    }

    /** Adds the condition (and its parameter) only when the value is present. */
    public SqlFilter when(Object value, String condition, String name) {
        if (value != null) {
            conditions.add(condition);
            params.put(name, value);
        }
        return this;
    }

    public String where() {
        return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
    }

    public String and() {
        return conditions.isEmpty() ? "" : " AND " + String.join(" AND ", conditions);
    }

    public Map<String, Object> params() {
        return params;
    }
}
