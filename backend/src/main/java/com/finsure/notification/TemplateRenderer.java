package com.finsure.notification;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Loads notification templates (tenant override, else platform) and substitutes {{placeholders}}. */
@Component
@RequiredArgsConstructor
public class TemplateRenderer {

    private final JdbcTemplate jdbc;

    public Rendered render(String code, String channel, UUID tenantId, Map<String, String> variables) {
        List<Rendered> rows = jdbc.query("""
                        SELECT subject, body FROM notification_templates
                        WHERE code = ? AND channel = ? AND locale = 'en' AND is_active
                          AND (tenant_id = ? OR tenant_id IS NULL)
                        ORDER BY tenant_id NULLS LAST LIMIT 1""",
                (rs, i) -> new Rendered(rs.getString("subject"), rs.getString("body")), code, channel, tenantId);
        if (rows.isEmpty()) {
            throw new IllegalStateException("Missing notification template " + code + "/" + channel);
        }
        Rendered template = rows.get(0);
        return new Rendered(substitute(template.subject(), variables), substitute(template.body(), variables));
    }

    static String substitute(String text, Map<String, String> variables) {
        if (text == null) {
            return null;
        }
        String result = text;
        for (var e : variables.entrySet()) {
            result = result.replace("{{" + e.getKey() + "}}", e.getValue() == null ? "" : e.getValue());
        }
        return result;
    }

    public record Rendered(String subject, String body) {
    }
}
