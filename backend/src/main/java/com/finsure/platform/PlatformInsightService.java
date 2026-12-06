package com.finsure.platform;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finsure.common.api.PageResponse;
import com.finsure.platform.dto.PlatformDtos.AuditRow;
import com.finsure.platform.dto.PlatformDtos.ExpiringRow;
import com.finsure.platform.dto.PlatformDtos.LoginRow;
import com.finsure.platform.dto.PlatformDtos.MonthAmount;
import com.finsure.platform.dto.PlatformDtos.PlatformDashboard;
import com.finsure.subscription.SubscriptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Platform dashboard figures and the platform-wide audit and sign-in logs. */
@Service
@RequiredArgsConstructor
public class PlatformInsightService {

    private final NamedParameterJdbcTemplate jdbc;
    private final PlatformGuard guard;
    private final PlatformCalendar calendar;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public PlatformDashboard dashboard() {
        guard.require();
        MapSqlParameterSource none = new MapSqlParameterSource();
        Map<String, Object> counts = jdbc.queryForMap("""
                SELECT
                  (SELECT count(*) FROM tenants WHERE status = 'ACTIVE') AS tenants_active,
                  (SELECT count(*) FROM tenants WHERE status = 'SUSPENDED') AS tenants_suspended,
                  (SELECT count(*) FROM stores WHERE status = 'ACTIVE') AS stores,
                  (SELECT count(*) FROM users WHERE status IN ('ACTIVE', 'PENDING') AND NOT is_platform_admin) AS users""", none);
        Map<String, Object> states = jdbc.queryForMap("""
                SELECT count(*) FILTER (WHERE state = 'ACTIVE') AS active, count(*) FILTER (WHERE state = 'ENDED') AS ended,
                       count(*) FILTER (WHERE state = 'NONE') AS none_state,
                       count(*) FILTER (WHERE state = 'ACTIVE' AND ends_at <= now() + interval '7 days') AS in7,
                       count(*) FILTER (WHERE state = 'ACTIVE' AND ends_at <= now() + interval '30 days') AS in30
                FROM (
                  SELECT t.id,
                    CASE WHEN EXISTS (SELECT 1 FROM tenant_subscriptions ts WHERE ts.tenant_id = t.id AND """
                + SubscriptionService.CURRENT_PERIOD_CONDITION + """
                ) THEN 'ACTIVE'
                         WHEN EXISTS (SELECT 1 FROM tenant_subscriptions ts WHERE ts.tenant_id = t.id AND ts.starts_at <= now())
                         THEN 'ENDED' ELSE 'NONE' END AS state,
                    (SELECT max(ts.ends_at) FROM tenant_subscriptions ts WHERE ts.tenant_id = t.id AND """
                + SubscriptionService.CURRENT_PERIOD_CONDITION + """
                ) AS ends_at
                  FROM tenants t WHERE t.status <> 'CLOSED') x""", none);

        ZoneId zone = calendar.zone();
        LocalDate today = calendar.today();
        YearMonth thisMonth = YearMonth.from(today);
        Long newTenants = jdbc.queryForObject("SELECT count(*) FROM tenants WHERE created_at >= :from",
                new MapSqlParameterSource("from", Timestamp.from(thisMonth.atDay(1).atStartOfDay(zone).toInstant())), Long.class);

        YearMonth first = thisMonth.minusMonths(5);
        Map<String, BigDecimal> byMonth = new HashMap<>();
        jdbc.query("""
                        SELECT to_char(paid_on, 'YYYY-MM') AS month, sum(amount) AS total FROM subscription_payments
                        WHERE paid_on >= :from GROUP BY 1""",
                new MapSqlParameterSource("from", java.sql.Date.valueOf(first.atDay(1))),
                rs -> {
                    byMonth.put(rs.getString("month"), rs.getBigDecimal("total"));
                });
        List<MonthAmount> months = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String key = first.plusMonths(i).toString();
            months.add(new MonthAmount(key, byMonth.getOrDefault(key, BigDecimal.ZERO)));
        }

        List<ExpiringRow> expiring = jdbc.query("""
                        SELECT t.id, t.name, p.name AS plan_name, ts.ends_at FROM tenants t
                        JOIN tenant_subscriptions ts ON ts.tenant_id = t.id
                        JOIN subscription_plans p ON p.id = ts.plan_id
                        WHERE t.status = 'ACTIVE' AND """ + SubscriptionService.CURRENT_PERIOD_CONDITION + """

                          AND ts.ends_at <= now() + interval '30 days'
                          AND NOT EXISTS (SELECT 1 FROM tenant_subscriptions nx WHERE nx.tenant_id = t.id
                                          AND nx.status IN ('TRIAL', 'ACTIVE', 'PAST_DUE') AND nx.starts_at >= ts.ends_at)
                        ORDER BY ts.ends_at LIMIT 20""", none,
                (rs, i) -> new ExpiringRow(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("plan_name"),
                        rs.getTimestamp("ends_at").toInstant(), calendar.daysUntil(rs.getTimestamp("ends_at").toInstant())));

        Long failedEmails = jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE status = 'FAILED'", new MapSqlParameterSource(), Long.class);
        return new PlatformDashboard(num(counts.get("tenants_active")), num(counts.get("tenants_suspended")),
                num(states.get("active")), num(states.get("ended")), num(states.get("none_state")), num(states.get("in7")),
                num(states.get("in30")), num(counts.get("stores")), num(counts.get("users")),
                newTenants == null ? 0 : newTenants, byMonth.getOrDefault(thisMonth.toString(), BigDecimal.ZERO), months,
                expiring, failedEmails == null ? 0 : failedEmails);
    }

    @Transactional(readOnly = true)
    public PageResponse<AuditRow> audit(UUID tenantId, String category, String action, String actor, LocalDate from,
                                        LocalDate to, int page, int size) {
        guard.require();
        int safeSize = Math.min(Math.max(size, 1), 200);
        int safePage = Math.max(page, 0);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("tenantId", tenantId, Types.OTHER)
                .addValue("category", upper(category), Types.VARCHAR)
                .addValue("action", StringUtils.hasText(action) ? "%" + action.trim().toUpperCase(Locale.ROOT) + "%" : null, Types.VARCHAR)
                .addValue("actor", StringUtils.hasText(actor) ? "%" + actor.trim().toLowerCase(Locale.ROOT) + "%" : null, Types.VARCHAR)
                .addValue("from", from == null ? null : Timestamp.from(calendar.startOf(from)), Types.TIMESTAMP)
                .addValue("to", to == null ? null : Timestamp.from(calendar.endAfter(to)), Types.TIMESTAMP)
                .addValue("limit", safeSize).addValue("offset", safePage * safeSize);
        String where = """
                FROM audit_logs a
                LEFT JOIN tenants t ON t.id = a.tenant_id
                LEFT JOIN organizations o ON o.id = a.organization_id
                LEFT JOIN users u ON u.id = a.actor_user_id
                WHERE (CAST(:tenantId AS uuid) IS NULL OR a.tenant_id = CAST(:tenantId AS uuid))
                  AND (CAST(:category AS varchar) IS NULL OR a.category = :category)
                  AND (CAST(:action AS varchar) IS NULL OR a.action LIKE :action)
                  AND (CAST(:actor AS varchar) IS NULL OR lower(u.email) LIKE :actor)
                  AND (CAST(:from AS timestamptz) IS NULL OR a.created_at >= CAST(:from AS timestamptz))
                  AND (CAST(:to AS timestamptz) IS NULL OR a.created_at < CAST(:to AS timestamptz))""";
        Long total = jdbc.queryForObject("SELECT count(*) " + where, params, Long.class);
        List<AuditRow> items = jdbc.query("""
                        SELECT a.id, a.created_at, a.tenant_id, t.name AS tenant_name, o.name AS org_name, u.email AS actor_email,
                               a.category, a.action, a.entity_type, a.outcome, a.details::text AS details, a.ip_address
                        """ + where + " ORDER BY a.created_at DESC, a.id LIMIT :limit OFFSET :offset", params,
                (rs, i) -> new AuditRow(rs.getObject("id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                        rs.getObject("tenant_id", UUID.class), rs.getString("tenant_name"), rs.getString("org_name"),
                        rs.getString("actor_email"), rs.getString("category"), rs.getString("action"),
                        rs.getString("entity_type"), rs.getString("outcome"), json(rs.getString("details")),
                        rs.getString("ip_address")));
        return page(items, total, safePage, safeSize);
    }

    @Transactional(readOnly = true)
    public PageResponse<LoginRow> logins(String email, String eventType, LocalDate from, LocalDate to, int page, int size) {
        guard.require();
        int safeSize = Math.min(Math.max(size, 1), 200);
        int safePage = Math.max(page, 0);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("email", StringUtils.hasText(email) ? "%" + email.trim().toLowerCase(Locale.ROOT) + "%" : null, Types.VARCHAR)
                .addValue("event", upper(eventType), Types.VARCHAR)
                .addValue("from", from == null ? null : Timestamp.from(calendar.startOf(from)), Types.TIMESTAMP)
                .addValue("to", to == null ? null : Timestamp.from(calendar.endAfter(to)), Types.TIMESTAMP)
                .addValue("limit", safeSize).addValue("offset", safePage * safeSize);
        String where = """
                FROM login_audit_logs l
                WHERE (CAST(:email AS varchar) IS NULL OR lower(l.email) LIKE :email)
                  AND (CAST(:event AS varchar) IS NULL OR l.event_type = :event)
                  AND (CAST(:from AS timestamptz) IS NULL OR l.created_at >= CAST(:from AS timestamptz))
                  AND (CAST(:to AS timestamptz) IS NULL OR l.created_at < CAST(:to AS timestamptz))""";
        Long total = jdbc.queryForObject("SELECT count(*) " + where, params, Long.class);
        List<LoginRow> items = jdbc.query("SELECT l.id, l.created_at, l.email, l.event_type, l.failure_reason, l.ip_address, l.user_agent "
                        + where + " ORDER BY l.created_at DESC, l.id LIMIT :limit OFFSET :offset", params,
                (rs, i) -> new LoginRow(rs.getObject("id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                        rs.getString("email"), rs.getString("event_type"), rs.getString("failure_reason"),
                        rs.getString("ip_address"), rs.getString("user_agent")));
        return page(items, total, safePage, safeSize);
    }

    private static <T> PageResponse<T> page(List<T> items, Long total, int page, int size) {
        long totalItems = total == null ? 0 : total;
        return new PageResponse<>(items, page, size, totalItems, (int) ((totalItems + size - 1) / size));
    }

    private JsonNode json(String text) {
        if (text == null) {
            return null;
        }
        try {
            return objectMapper.readTree(text);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static String upper(String v) {
        return StringUtils.hasText(v) ? v.trim().toUpperCase(Locale.ROOT) : null;
    }

    private static long num(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }
}
