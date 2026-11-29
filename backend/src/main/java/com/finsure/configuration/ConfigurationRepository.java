package com.finsure.configuration;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** JDBC access to configuration_definitions / configuration_values (JSONB and array columns). */
@Repository
@RequiredArgsConstructor
public class ConfigurationRepository {

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    private static final String DEF_COLUMNS = """
            id, config_key, module_code, category, name, description, data_type, allowed_values::text AS allowed_values,
            min_value, max_value, validation_regex, default_value::text AS default_value, allowed_scopes,
            user_overridable, is_sensitive, required_permission, display_order""";

    public List<ConfigDefinition> findAllDefinitions() {
        return jdbc.query("SELECT " + DEF_COLUMNS + " FROM configuration_definitions ORDER BY module_code, category, display_order",
                (rs, i) -> mapDefinition(rs));
    }

    public Optional<ConfigDefinition> findDefinition(String key) {
        return jdbc.query("SELECT " + DEF_COLUMNS + " FROM configuration_definitions WHERE config_key = :key",
                new MapSqlParameterSource("key", key), (rs, i) -> mapDefinition(rs)).stream().findFirst();
    }

    /** All values stored at the given chain's scopes (platform plus any non-null ids). */
    public List<StoredValue> findValuesForChain(ConfigChain chain) {
        List<String> clauses = new ArrayList<>();
        clauses.add("v.scope_type = 'PLATFORM'");
        MapSqlParameterSource params = new MapSqlParameterSource();
        addClause(clauses, params, "ORGANIZATION", chain.organizationId());
        addClause(clauses, params, "COMPANY", chain.companyId());
        addClause(clauses, params, "STORE", chain.storeId());
        addClause(clauses, params, "USER", chain.userId());
        String sql = """
                SELECT v.id, v.definition_id, d.config_key, v.scope_type, v.scope_id, v.value::text AS value, v.version,
                       v.updated_at, v.updated_by
                FROM configuration_values v JOIN configuration_definitions d ON d.id = v.definition_id
                WHERE\s""" + String.join(" OR ", clauses);
        return jdbc.query(sql, params, (rs, i) -> mapValue(rs));
    }

    public List<StoredValue> findValuesAtScope(ConfigScope scope, UUID scopeId) {
        String where = scope == ConfigScope.PLATFORM ? "v.scope_type = 'PLATFORM'" : "v.scope_type = :scope AND v.scope_id = :id";
        return jdbc.query("""
                        SELECT v.id, v.definition_id, d.config_key, v.scope_type, v.scope_id, v.value::text AS value, v.version,
                               v.updated_at, v.updated_by
                        FROM configuration_values v JOIN configuration_definitions d ON d.id = v.definition_id
                        WHERE\s""" + where + " ORDER BY d.config_key",
                new MapSqlParameterSource().addValue("scope", scope.name()).addValue("id", scopeId, Types.OTHER),
                (rs, i) -> mapValue(rs));
    }

    public Optional<StoredValue> findValue(UUID definitionId, ConfigScope scope, UUID scopeId) {
        String where = scope == ConfigScope.PLATFORM
                ? "v.scope_type = 'PLATFORM'"
                : "v.scope_type = :scope AND v.scope_id = :id";
        return jdbc.query("""
                        SELECT v.id, v.definition_id, d.config_key, v.scope_type, v.scope_id, v.value::text AS value, v.version,
                               v.updated_at, v.updated_by
                        FROM configuration_values v JOIN configuration_definitions d ON d.id = v.definition_id
                        WHERE v.definition_id = :def AND\s""" + where + " FOR UPDATE OF v",
                new MapSqlParameterSource().addValue("def", definitionId).addValue("scope", scope.name())
                        .addValue("id", scopeId, Types.OTHER),
                (rs, i) -> mapValue(rs)).stream().findFirst();
    }

    public void insert(UUID definitionId, UUID tenantId, ConfigScope scope, UUID scopeId, JsonNode value, UUID actor) {
        jdbc.update("""
                        INSERT INTO configuration_values (definition_id, tenant_id, scope_type, scope_id, value, created_by, updated_by)
                        VALUES (:def, :tenant, :scope, :scopeId, CAST(:value AS jsonb), :actor, :actor)""",
                new MapSqlParameterSource().addValue("def", definitionId).addValue("tenant", tenantId, Types.OTHER)
                        .addValue("scope", scope.name()).addValue("scopeId", scopeId, Types.OTHER)
                        .addValue("value", value.toString()).addValue("actor", actor, Types.OTHER));
    }

    public void update(UUID valueId, JsonNode value, UUID actor) {
        jdbc.update("""
                        UPDATE configuration_values SET value = CAST(:value AS jsonb), updated_at = now(), updated_by = :actor,
                               version = version + 1
                        WHERE id = :id""",
                new MapSqlParameterSource().addValue("value", value.toString()).addValue("actor", actor, Types.OTHER)
                        .addValue("id", valueId));
    }

    public void delete(UUID valueId) {
        jdbc.update("DELETE FROM configuration_values WHERE id = :id", new MapSqlParameterSource("id", valueId));
    }

    /** Display names of users (full name, else email). */
    public java.util.Map<UUID, String> userNames(java.util.Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Map<UUID, String> names = new java.util.HashMap<>();
        jdbc.query("""
                        SELECT u.id, COALESCE(p.full_name, u.email) AS name FROM users u
                        LEFT JOIN user_profiles p ON p.user_id = u.id WHERE u.id IN (:ids)""",
                new MapSqlParameterSource("ids", ids),
                rs -> {
                    names.put(rs.getObject("id", UUID.class), rs.getString("name"));
                });
        return names;
    }

    /** Name of an organization, company or store (null for platform). */
    public String scopeName(ConfigScope scope, UUID id) {
        String table = switch (scope) {
            case ORGANIZATION -> "organizations";
            case COMPANY -> "companies";
            case STORE -> "stores";
            default -> null;
        };
        if (table == null || id == null) {
            return null;
        }
        return jdbc.query("SELECT name FROM " + table + " WHERE id = :id", new MapSqlParameterSource("id", id),
                (rs, i) -> rs.getString("name")).stream().findFirst().orElse(null);
    }

    /** A level of the history filter: scope and id (id null for PLATFORM). */
    public record ScopeRef(ConfigScope scope, UUID id) {
    }

    /** Configuration change audit rows for the given levels, newest first. */
    public List<HistoryRow> history(List<ScopeRef> levels, String key, int limit, int offset) {
        if (levels.isEmpty()) {
            return List.of();
        }
        MapSqlParameterSource params = new MapSqlParameterSource().addValue("limit", limit).addValue("offset", offset);
        List<String> clauses = new ArrayList<>();
        for (int i = 0; i < levels.size(); i++) {
            ScopeRef ref = levels.get(i);
            if (ref.scope() == ConfigScope.PLATFORM) {
                clauses.add("(a.details->>'scope' = 'PLATFORM' AND a.tenant_id IS NULL)");
            } else {
                clauses.add("(a.details->>'scope' = :s" + i + " AND a.details->>'scopeId' = :id" + i + ")");
                params.addValue("s" + i, ref.scope().name()).addValue("id" + i, ref.id().toString());
            }
        }
        String keyClause = "";
        if (key != null) {
            keyClause = " AND a.details->>'key' = :key";
            params.addValue("key", key);
        }
        return jdbc.query("""
                        SELECT a.id, a.created_at, a.action, a.details->>'key' AS config_key, a.details->>'scope' AS scope,
                               a.details->>'scopeId' AS scope_id, a.before_data::text AS before_data,
                               a.after_data::text AS after_data, COALESCE(p.full_name, u.email) AS actor
                        FROM audit_logs a
                        LEFT JOIN users u ON u.id = a.actor_user_id
                        LEFT JOIN user_profiles p ON p.user_id = a.actor_user_id
                        WHERE a.category = 'CONFIGURATION' AND a.entity_type = 'configuration_value'
                          AND (""" + String.join(" OR ", clauses) + ")" + keyClause
                        + " ORDER BY a.created_at DESC, a.id LIMIT :limit OFFSET :offset",
                params,
                (rs, i) -> new HistoryRow(rs.getObject("id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                        rs.getString("action"), rs.getString("config_key"), ConfigScope.valueOf(rs.getString("scope")),
                        rs.getString("scope_id") == null ? null : UUID.fromString(rs.getString("scope_id")),
                        parse(rs.getString("before_data")), parse(rs.getString("after_data")), rs.getString("actor")));
    }

    public record HistoryRow(UUID id, java.time.Instant at, String action, String key, ConfigScope scope, UUID scopeId,
                             JsonNode before, JsonNode after, String actorName) {
    }

    private static void addClause(List<String> clauses, MapSqlParameterSource params, String scope, UUID id) {
        if (id != null) {
            String p = scope.toLowerCase() + "Id";
            clauses.add("(v.scope_type = '" + scope + "' AND v.scope_id = :" + p + ")");
            params.addValue(p, id);
        }
    }

    private ConfigDefinition mapDefinition(ResultSet rs) throws SQLException {
        Array scopesArray = rs.getArray("allowed_scopes");
        Set<ConfigScope> scopes = EnumSet.noneOf(ConfigScope.class);
        if (scopesArray != null) {
            scopes.addAll(Arrays.stream((Object[]) scopesArray.getArray())
                    .map(o -> ConfigScope.valueOf(o.toString())).collect(Collectors.toSet()));
        }
        return new ConfigDefinition(
                rs.getObject("id", UUID.class), rs.getString("config_key"), rs.getString("module_code"),
                rs.getString("category"), rs.getString("name"), rs.getString("description"), rs.getString("data_type"),
                parse(rs.getString("allowed_values")), rs.getBigDecimal("min_value"), rs.getBigDecimal("max_value"),
                rs.getString("validation_regex"), parse(rs.getString("default_value")), scopes,
                rs.getBoolean("user_overridable"), rs.getBoolean("is_sensitive"), rs.getString("required_permission"),
                rs.getInt("display_order"));
    }

    private StoredValue mapValue(ResultSet rs) throws SQLException {
        return new StoredValue(rs.getObject("id", UUID.class), rs.getObject("definition_id", UUID.class),
                rs.getString("config_key"), ConfigScope.valueOf(rs.getString("scope_type")),
                rs.getObject("scope_id", UUID.class), parse(rs.getString("value")), rs.getLong("version"),
                rs.getTimestamp("updated_at").toInstant(), rs.getObject("updated_by", UUID.class));
    }

    private JsonNode parse(String json) {
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid JSON in configuration table", e);
        }
    }

    public record StoredValue(UUID id, UUID definitionId, String key, ConfigScope scope, UUID scopeId, JsonNode value,
                              long version, java.time.Instant updatedAt, UUID updatedBy) {
    }
}
