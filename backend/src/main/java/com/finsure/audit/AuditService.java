package com.finsure.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finsure.common.web.ClientInfo;
import com.finsure.common.web.RequestIdFilter;
import com.finsure.security.principal.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Append-only audit trail (audit_logs). Business changes are audited inside the business
 * transaction ({@link #record}), so the audit row and the change commit or roll back together.
 * Security denials use {@link #recordIndependent}, which commits in its own transaction.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    @Transactional(propagation = Propagation.REQUIRED)
    public void record(AuditEvent event) {
        insert(event);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIndependent(AuditEvent event) {
        insert(event);
    }

    private void insert(AuditEvent e) {
        ClientInfo client = ClientInfo.current();
        jdbcTemplate.update("""
                        INSERT INTO audit_logs (tenant_id, organization_id, company_id, store_id, actor_user_id, category,
                                                action, entity_type, entity_id, outcome, before_data, after_data, details,
                                                ip_address, user_agent, request_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?, ?)""",
                e.tenantId(), e.organizationId(), e.companyId(), e.storeId(),
                e.actorUserId() != null ? e.actorUserId() : SecurityUtils.currentUserIdOptional().orElse(null),
                e.category().name(), e.action(), e.entityType(), e.entityId(),
                (e.outcome() != null ? e.outcome() : AuditOutcome.SUCCESS).name(),
                toJson(e.before()), toJson(e.after()), toJson(e.details()),
                client.ipAddress(), client.userAgent(), MDC.get(RequestIdFilter.MDC_KEY));
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            log.warn("Could not serialize audit payload", ex);
            return "{\"error\":\"unserializable\"}";
        }
    }
}
