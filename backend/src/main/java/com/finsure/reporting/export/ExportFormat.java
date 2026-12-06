package com.finsure.reporting.export;

import com.finsure.reporting.ReportModel.ColumnType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Cell formatting shared by the writers. */
final class ExportFormat {

    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");
    static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

    private ExportFormat() {
    }

    /** Machine-readable value for CSV: plain numbers, ISO-like dates. */
    static String plain(Object v, ColumnType type) {
        if (v == null) {
            return "";
        }
        if (v instanceof BigDecimal b) {
            if (type == ColumnType.MONEY) {
                return b.setScale(2, RoundingMode.HALF_UP).toPlainString();
            }
            BigDecimal s = b.stripTrailingZeros();
            return s.scale() < 0 ? s.setScale(0).toPlainString() : s.toPlainString();
        }
        if (v instanceof LocalDate d) {
            return DATE.format(d);
        }
        if (v instanceof Instant i) {
            return DATETIME.format(i.atZone(ZONE));
        }
        if (v instanceof Boolean b) {
            return b ? "Yes" : "No";
        }
        return v.toString();
    }

    /** Human-readable value for PDF, with Indian digit grouping for amounts. */
    static String display(Object v, ColumnType type) {
        if (v instanceof BigDecimal b) {
            return switch (type) {
                case MONEY -> indian(b.setScale(2, RoundingMode.HALF_UP));
                case PERCENT -> b.setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
                case QTY -> b.stripTrailingZeros().scale() <= 0 ? b.setScale(0).toPlainString()
                        : b.stripTrailingZeros().toPlainString();
                default -> b.stripTrailingZeros().scale() <= 0 ? b.setScale(0).toPlainString()
                        : b.stripTrailingZeros().toPlainString();
            };
        }
        return plain(v, type);
    }

    /** 1234567.50 → 12,34,567.50 */
    static String indian(BigDecimal amount) {
        boolean negative = amount.signum() < 0;
        String s = amount.abs().setScale(2, RoundingMode.HALF_UP).toPlainString();
        String whole = s.substring(0, s.indexOf('.'));
        String frac = s.substring(s.indexOf('.'));
        StringBuilder out = new StringBuilder();
        int n = whole.length();
        if (n <= 3) {
            out.append(whole);
        } else {
            String head = whole.substring(0, n - 3);
            String tail = whole.substring(n - 3);
            StringBuilder h = new StringBuilder();
            for (int i = head.length(); i > 0; i -= 2) {
                h.insert(0, head.substring(Math.max(0, i - 2), i));
                if (i - 2 > 0) {
                    h.insert(0, ',');
                }
            }
            out.append(h).append(',').append(tail);
        }
        return (negative ? "-" : "") + out + frac;
    }

    static DecimalFormat plainNumber() {
        return new DecimalFormat("0.###", DecimalFormatSymbols.getInstance(Locale.ROOT));
    }
}
