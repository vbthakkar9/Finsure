package com.finsure.reporting;

import com.finsure.common.exception.BusinessException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Value types of the reporting framework. */
public final class ReportModel {

    private ReportModel() {
    }

    public enum Area { SALES, PURCHASE, STOCK, EXPIRY }

    /** How a column is shown and exported. */
    public enum ColumnType { TEXT, DATE, DATETIME, QTY, MONEY, PERCENT, NUMBER }

    public record Column(String key, String label, ColumnType type, boolean total) {

        public static Column text(String key, String label) {
            return new Column(key, label, ColumnType.TEXT, false);
        }

        public static Column date(String key, String label) {
            return new Column(key, label, ColumnType.DATE, false);
        }

        public static Column money(String key, String label) {
            return new Column(key, label, ColumnType.MONEY, true);
        }

        public static Column qty(String key, String label) {
            return new Column(key, label, ColumnType.QTY, true);
        }

        public static Column number(String key, String label, boolean total) {
            return new Column(key, label, ColumnType.NUMBER, total);
        }

        public static Column percent(String key, String label) {
            return new Column(key, label, ColumnType.PERCENT, false);
        }
    }

    public enum ParameterType { DATE_RANGE, STORE, SELECT, PRODUCT, SUPPLIER, CUSTOMER, NUMBER }

    public record Option(String value, String label) {
    }

    /** A report parameter. DATE_RANGE uses the keys "from" and "to". */
    public record Parameter(String key, String label, ParameterType type, boolean required, List<Option> options,
                            String defaultValue) {

        public static Parameter dateRange() {
            return new Parameter("from", "Period", ParameterType.DATE_RANGE, true, List.of(), "THIS_MONTH");
        }

        public static Parameter store() {
            return new Parameter("storeId", "Store", ParameterType.STORE, false, List.of(), null);
        }

        public static Parameter select(String key, String label, String defaultValue, Option... options) {
            return new Parameter(key, label, ParameterType.SELECT, true, List.of(options), defaultValue);
        }

        public static Parameter of(String key, String label, ParameterType type) {
            return new Parameter(key, label, type, false, List.of(), null);
        }

        public static Parameter number(String key, String label, String defaultValue) {
            return new Parameter(key, label, ParameterType.NUMBER, false, List.of(), defaultValue);
        }
    }

    /**
     * Who runs the report and over which stores: resolved and authorized at request time, and
     * stored with a background export so the job needs no request context.
     */
    public record Scope(UUID tenantId, UUID organizationId, UUID userId, Set<UUID> storeIds, LocalDate today,
                        boolean canSeeCost) {
    }

    /** Parameter values as sent by the client (all strings). */
    public record Params(Map<String, String> values) {

        public String get(String key) {
            String v = values.get(key);
            return v == null || v.isBlank() ? null : v.trim();
        }

        public LocalDate date(String key) {
            String v = get(key);
            try {
                return v == null ? null : LocalDate.parse(v);
            } catch (RuntimeException e) {
                throw BusinessException.badRequest("INVALID_PARAMETER", key, "Enter a valid date");
            }
        }

        public UUID uuid(String key) {
            String v = get(key);
            try {
                return v == null ? null : UUID.fromString(v);
            } catch (RuntimeException e) {
                throw BusinessException.badRequest("INVALID_PARAMETER", key, "Invalid value");
            }
        }

        public Integer integer(String key, Integer fallback) {
            String v = get(key);
            try {
                return v == null ? fallback : Integer.valueOf(v);
            } catch (RuntimeException e) {
                throw BusinessException.badRequest("INVALID_PARAMETER", key, "Enter a whole number");
            }
        }

        public String choice(String key, String fallback, Set<String> allowed) {
            String v = get(key);
            if (v == null) {
                return fallback;
            }
            if (!allowed.contains(v)) {
                throw BusinessException.badRequest("INVALID_PARAMETER", key, "Unknown option " + v);
            }
            return v;
        }

        public LocalDate from() {
            return date("from");
        }

        public LocalDate to() {
            return date("to");
        }
    }

    /**
     * The SQL of a report: a SELECT whose column aliases are the report's column keys, its named
     * parameters and its ORDER BY. The engine pages, counts, totals and streams it.
     */
    public record Query(String sql, Map<String, Object> params, String orderBy) {
    }

    public record Page(List<Column> columns, List<Map<String, Object>> rows, Map<String, BigDecimal> totals,
                       long totalRows, int page, int size) {
    }

    public record Info(String code, String title, String description, Area area, List<Parameter> parameters,
                       boolean canExport) {
    }
}
