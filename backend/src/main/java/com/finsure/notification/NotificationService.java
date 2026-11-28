package com.finsure.notification;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** In-app notifications. Users can only read and acknowledge their own notifications. */
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final JdbcTemplate jdbc;
    private final TemplateRenderer templateRenderer;

    @Transactional
    public void notifyFromTemplate(UUID userId, UUID tenantId, UUID orgId, String templateCode,
                                   Map<String, String> variables, String link) {
        TemplateRenderer.Rendered msg = templateRenderer.render(templateCode, "IN_APP", tenantId, variables);
        jdbc.update("""
                        INSERT INTO notifications (tenant_id, organization_id, user_id, type, severity, title, message, link)
                        VALUES (?, ?, ?, ?, 'INFO', ?, ?, ?)""",
                tenantId, orgId, userId, templateCode, msg.subject(), msg.body(), link);
    }

    @Transactional(readOnly = true)
    public NotificationList listForUser(UUID userId, int limit) {
        List<NotificationDto> items = jdbc.query("""
                        SELECT id, type, severity, title, message, link, read_at, created_at
                        FROM notifications WHERE user_id = ? ORDER BY created_at DESC LIMIT ?""",
                (rs, i) -> new NotificationDto(rs.getObject("id", UUID.class), rs.getString("type"),
                        rs.getString("severity"), rs.getString("title"), rs.getString("message"), rs.getString("link"),
                        rs.getTimestamp("read_at") == null ? null : rs.getTimestamp("read_at").toInstant(),
                        rs.getTimestamp("created_at").toInstant()),
                userId, limit);
        Long unread = jdbc.queryForObject("SELECT count(*) FROM notifications WHERE user_id = ? AND read_at IS NULL",
                Long.class, userId);
        return new NotificationList(items, unread == null ? 0 : unread);
    }

    @Transactional
    public boolean markRead(UUID userId, UUID notificationId) {
        return jdbc.update("UPDATE notifications SET read_at = now() WHERE id = ? AND user_id = ? AND read_at IS NULL",
                notificationId, userId) > 0;
    }

    @Transactional
    public int markAllRead(UUID userId) {
        return jdbc.update("UPDATE notifications SET read_at = now() WHERE user_id = ? AND read_at IS NULL", userId);
    }

    public record NotificationDto(UUID id, String type, String severity, String title, String message, String link,
                                  Instant readAt, Instant createdAt) {
    }

    public record NotificationList(List<NotificationDto> items, long unreadCount) {
    }
}
