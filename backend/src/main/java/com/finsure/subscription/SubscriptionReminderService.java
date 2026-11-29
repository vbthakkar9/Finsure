package com.finsure.subscription;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import com.finsure.notification.NotificationSender;
import com.finsure.notification.NotificationService;
import com.finsure.notification.TemplateRenderer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Renewal reminders. Once a day, owners of each tenant are notified (in-app and email) when the
 * period in force ends within one of the {@code subscription.reminder_days}, and once when it has
 * ended without a follow-up period. {@code subscription_reminders} makes every reminder one-off,
 * so a rerun sends nothing new. A period already followed by another period is not reminded.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SubscriptionReminderService {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    private final JdbcTemplate jdbc;
    private final ConfigurationService configurationService;
    private final NotificationService notificationService;
    private final NotificationSender notificationSender;
    private final TemplateRenderer templateRenderer;
    private final TransactionTemplate transactionTemplate;

    @Scheduled(cron = "${finsure.subscription.reminder-cron:0 0 2 * * *}", zone = "${finsure.subscription.reminder-zone:Asia/Kolkata}")
    public void scheduledRun() {
        Result r = run();
        log.info("Subscription reminders: {} expiring, {} ended", r.expiring(), r.ended());
    }

    /** One pass; each tenant is handled in its own transaction. */
    public Result run() {
        TreeSet<Integer> thresholds = thresholds();
        int maxDays = thresholds.isEmpty() ? 0 : thresholds.last();
        int expiring = 0;
        int ended = 0;

        // Periods in force that end within the largest threshold and have no follow-up period.
        List<Row> soon = jdbc.query("""
                        SELECT ts.id, ts.tenant_id, t.name AS tenant_name, p.name AS plan_name, ts.ends_at
                        FROM tenant_subscriptions ts JOIN tenants t ON t.id = ts.tenant_id AND t.status = 'ACTIVE'
                        JOIN subscription_plans p ON p.id = ts.plan_id
                        WHERE """ + SubscriptionService.CURRENT_PERIOD_CONDITION + """

                          AND ts.ends_at <= now() + make_interval(days => ?)
                          AND NOT EXISTS (SELECT 1 FROM tenant_subscriptions nx WHERE nx.tenant_id = ts.tenant_id
                                          AND nx.id <> ts.id AND nx.status IN ('TRIAL', 'ACTIVE', 'PAST_DUE')
                                          AND nx.starts_at >= ts.ends_at)""",
                ROW, maxDays);
        for (Row row : soon) {
            long days = Math.max(0, (Duration.between(Instant.now(), row.endsAt()).getSeconds() + 86_399) / 86_400);
            // The tightest threshold not yet passed; all looser ones count as covered by it.
            List<Integer> due = new ArrayList<>(thresholds.tailSet((int) Math.max(days, 0), true));
            if (due.isEmpty()) {
                continue;
            }
            Boolean sent = transactionTemplate.execute(status -> {
                int inserted = 0;
                for (int d : due) {
                    inserted += jdbc.update("""
                            INSERT INTO subscription_reminders (tenant_subscription_id, days_before) VALUES (?, ?)
                            ON CONFLICT DO NOTHING""", row.id(), d);
                }
                if (inserted == 0) {
                    return false;
                }
                notifyOwners(row, "SUBSCRIPTION_EXPIRING", Map.of("days", String.valueOf(days)));
                return true;
            });
            if (Boolean.TRUE.equals(sent)) {
                expiring++;
            }
        }

        // Latest started period of each tenant that has ended, when nothing is in force now.
        List<Row> over = jdbc.query("""
                SELECT DISTINCT ON (ts.tenant_id) ts.id, ts.tenant_id, t.name AS tenant_name, p.name AS plan_name, ts.ends_at
                FROM tenant_subscriptions ts JOIN tenants t ON t.id = ts.tenant_id AND t.status = 'ACTIVE'
                JOIN subscription_plans p ON p.id = ts.plan_id
                WHERE ts.starts_at <= now() AND ts.ends_at IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM tenant_subscriptions cur WHERE cur.tenant_id = ts.tenant_id
                                  AND cur.status IN ('TRIAL', 'ACTIVE', 'PAST_DUE') AND cur.starts_at <= now()
                                  AND (cur.ends_at IS NULL OR cur.ends_at > now()))
                ORDER BY ts.tenant_id, ts.starts_at DESC""", ROW);
        for (Row row : over) {
            if (row.endsAt().isAfter(Instant.now())) {
                continue; // cancelled before its end date: owners were informed by the administrator
            }
            Boolean sent = transactionTemplate.execute(status -> {
                int inserted = jdbc.update("""
                        INSERT INTO subscription_reminders (tenant_subscription_id, days_before) VALUES (?, 0)
                        ON CONFLICT DO NOTHING""", row.id());
                if (inserted == 0) {
                    return false;
                }
                notifyOwners(row, "SUBSCRIPTION_ENDED", Map.of());
                return true;
            });
            if (Boolean.TRUE.equals(sent)) {
                ended++;
            }
        }
        return new Result(expiring, ended);
    }

    private void notifyOwners(Row row, String template, Map<String, String> extra) {
        ZoneId zone = ZoneId.of("Asia/Kolkata");
        try {
            zone = ZoneId.of(configurationService.getString("general.timezone", ConfigChain.PLATFORM));
        } catch (RuntimeException ignored) {
            // keep the default
        }
        // ends_at is exclusive: the last day of the period is the day before.
        String endDate = DATE.format(row.endsAt().minusSeconds(1).atZone(zone));
        List<Owner> owners = jdbc.query("""
                        SELECT DISTINCT o.owner_user_id, o.id AS org_id, u.email, COALESCE(pr.full_name, '') AS name
                        FROM organizations o JOIN users u ON u.id = o.owner_user_id AND u.status = 'ACTIVE'
                        LEFT JOIN user_profiles pr ON pr.user_id = u.id
                        WHERE o.tenant_id = ? AND o.status = 'ACTIVE'""",
                (rs, i) -> new Owner(rs.getObject("owner_user_id", UUID.class), rs.getObject("org_id", UUID.class),
                        rs.getString("email"), rs.getString("name")), row.tenantId());
        java.util.Set<UUID> emailed = new java.util.HashSet<>();
        for (Owner owner : owners) {
            Map<String, String> vars = new java.util.HashMap<>(extra);
            vars.put("tenantName", row.tenantName());
            vars.put("planName", row.planName());
            vars.put("endDate", endDate);
            vars.put("name", owner.name());
            notificationService.notifyFromTemplate(owner.userId(), row.tenantId(), owner.orgId(), template, vars, "/");
            if (emailed.add(owner.userId())) {
                TemplateRenderer.Rendered mail = templateRenderer.render(template, "EMAIL", null, vars);
                notificationSender.sendEmail(owner.email(), mail.subject(), mail.body());
            }
        }
    }

    private TreeSet<Integer> thresholds() {
        TreeSet<Integer> days = new TreeSet<>();
        JsonNode value = configurationService.resolve("subscription.reminder_days", ConfigChain.PLATFORM).value();
        if (value != null && value.isArray()) {
            value.forEach(n -> {
                if (n.canConvertToInt() && n.asInt() > 0) {
                    days.add(n.asInt());
                }
            });
        }
        return days;
    }

    private static final org.springframework.jdbc.core.RowMapper<Row> ROW = (rs, i) -> new Row(
            rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), rs.getString("tenant_name"),
            rs.getString("plan_name"), rs.getTimestamp("ends_at").toInstant());

    private record Row(UUID id, UUID tenantId, String tenantName, String planName, Instant endsAt) {
    }

    private record Owner(UUID userId, UUID orgId, String email, String name) {
    }

    public record Result(int expiring, int ended) {
    }
}
