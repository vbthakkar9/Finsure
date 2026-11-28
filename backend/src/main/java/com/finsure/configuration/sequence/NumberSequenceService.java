package com.finsure.configuration.sequence;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Gap-free, concurrency-safe document numbers (invoice, store codes ...). The sequence row is
 * created on first use and then locked with SELECT ... FOR UPDATE, so numbers are allocated
 * in the caller's transaction and roll back with it.
 */
@Service
@RequiredArgsConstructor
public class NumberSequenceService {

    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public String next(UUID tenantId, String sequenceKey, String scopeType, UUID scopeId, String periodKey,
                       String prefix, int padding) {
        jdbc.update("""
                        INSERT INTO number_sequences (tenant_id, sequence_key, scope_type, scope_id, period_key, prefix, padding)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (tenant_id, sequence_key, scope_type, scope_id, period_key) DO NOTHING""",
                tenantId, sequenceKey, scopeType, scopeId, periodKey, prefix, padding);
        Long value = jdbc.queryForObject("""
                        SELECT next_value FROM number_sequences
                        WHERE tenant_id = ? AND sequence_key = ? AND scope_type = ? AND scope_id = ? AND period_key = ?
                        FOR UPDATE""",
                Long.class, tenantId, sequenceKey, scopeType, scopeId, periodKey);
        jdbc.update("""
                        UPDATE number_sequences SET next_value = next_value + 1, updated_at = now(), version = version + 1
                        WHERE tenant_id = ? AND sequence_key = ? AND scope_type = ? AND scope_id = ? AND period_key = ?""",
                tenantId, sequenceKey, scopeType, scopeId, periodKey);
        return format(prefix, value, padding);
    }

    static String format(String prefix, long value, int padding) {
        String number = String.format("%0" + padding + "d", value);
        return prefix == null || prefix.isEmpty() ? number : prefix + number;
    }
}
