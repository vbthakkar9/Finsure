package com.finsure.configuration;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.authorization.ContextAccessDeniedException;
import com.finsure.authorization.ScopeType;
import com.finsure.common.exception.BusinessException;
import com.finsure.configuration.dto.ConfigValueDto;
import com.finsure.configuration.dto.EffectiveConfigDto;
import com.finsure.security.principal.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Configuration engine: definitions, scoped overrides and inheritance-based resolution.
 * Values are always read from the database (no cache), so changes apply immediately.
 */
@Service
@RequiredArgsConstructor
public class ConfigurationService {

    private final ConfigurationRepository repository;
    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final AuditService auditService;

    // ---------------------------------------------------------------- reads

    public List<ConfigDefinition> definitions() {
        return repository.findAllDefinitions();
    }

    /** All effective values for a chain, in definition order. */
    @Transactional(readOnly = true)
    public List<EffectiveConfigDto> effective(ConfigChain chain) {
        Map<String, Map<ConfigScope, JsonNode>> values = groupValues(chain);
        return repository.findAllDefinitions().stream()
                .map(def -> EffectiveConfigDto.of(def, ConfigurationResolver.resolve(def, chain,
                        values.getOrDefault(def.key(), Map.of()))))
                .toList();
    }

    @Transactional(readOnly = true)
    public ResolvedConfig resolve(String key, ConfigChain chain) {
        ConfigDefinition def = repository.findDefinition(key)
                .orElseThrow(() -> new IllegalArgumentException("Unknown configuration key " + key));
        return ConfigurationResolver.resolve(def, chain, groupValues(chain).getOrDefault(key, Map.of()));
    }

    public boolean getBoolean(String key, ConfigChain chain) {
        return resolve(key, chain).value().asBoolean();
    }

    public int getInt(String key, ConfigChain chain) {
        return resolve(key, chain).value().asInt();
    }

    public String getString(String key, ConfigChain chain) {
        return resolve(key, chain).value().asText();
    }

    /** Overrides stored directly at one scope (requires CONFIG_VIEW there). */
    @Transactional(readOnly = true)
    public List<ConfigValueDto> valuesAtScope(ConfigScope scope, UUID scopeId) {
        authorize(scope, scopeId, "CONFIG_VIEW");
        return repository.findValuesAtScope(scope, scopeId).stream().map(ConfigValueDto::of).toList();
    }

    // ---------------------------------------------------------------- writes

    @Transactional
    public ConfigValueDto setValue(ConfigScope scope, UUID scopeId, String key, JsonNode value) {
        ConfigDefinition def = requireDefinition(key);
        if (!def.allows(scope)) {
            throw BusinessException.badRequest("SCOPE_NOT_ALLOWED",
                    def.name() + " cannot be set at " + scope.name().toLowerCase() + " level");
        }
        Target target = authorize(scope, scopeId, def.requiredPermission());
        ConfigValueValidator.validate(def, value);

        UUID actor = SecurityUtils.currentUserId();
        var existing = repository.findValue(def.id(), scope, scopeId);
        JsonNode before = existing.map(ConfigurationRepository.StoredValue::value).orElse(null);
        if (existing.isPresent()) {
            repository.update(existing.get().id(), value, actor);
        } else {
            repository.insert(def.id(), target.tenantId(), scope, scopeId, value, actor);
        }
        audit(target, def, scope, scopeId, "CONFIG_SET", before, value);
        return repository.findValue(def.id(), scope, scopeId).map(ConfigValueDto::of).orElseThrow();
    }

    @Transactional
    public void removeValue(ConfigScope scope, UUID scopeId, String key) {
        ConfigDefinition def = requireDefinition(key);
        Target target = authorize(scope, scopeId, def.requiredPermission());
        var existing = repository.findValue(def.id(), scope, scopeId)
                .orElseThrow(() -> BusinessException.notFound("Configuration override"));
        repository.delete(existing.id());
        audit(target, def, scope, scopeId, "CONFIG_REMOVE", existing.value(), null);
    }

    // ---------------------------------------------------------------- internals

    private Target authorize(ConfigScope scope, UUID scopeId, String permission) {
        UUID userId = SecurityUtils.currentUserId();
        switch (scope) {
            case PLATFORM -> {
                if (!authorizationService.isPlatformAdmin(SecurityContextHolder.getContext().getAuthentication())) {
                    throw new AccessDeniedException("Platform administrator required");
                }
                return new Target(null, null);
            }
            case USER -> {
                if (!userId.equals(scopeId)) {
                    throw new AccessDeniedException("User preferences can only be changed by the user");
                }
                return new Target(null, null);
            }
            case ORGANIZATION -> {
                AuthorizedContext ctx = contextResolver.forOrganization(userId, requireId(scopeId))
                        .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.ORGANIZATION, scopeId));
                authorizationService.require(ctx, permission);
                return new Target(ctx.tenantId(), ctx);
            }
            case COMPANY -> {
                AuthorizedContext ctx = contextResolver.forCompany(userId, requireId(scopeId))
                        .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.COMPANY, scopeId));
                authorizationService.require(ctx, permission);
                return new Target(ctx.tenantId(), ctx);
            }
            case STORE -> {
                AuthorizedContext ctx = contextResolver.forStore(userId, requireId(scopeId))
                        .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.STORE, scopeId));
                authorizationService.require(ctx, permission);
                return new Target(ctx.tenantId(), ctx);
            }
            default -> throw new IllegalStateException();
        }
    }

    private void audit(Target target, ConfigDefinition def, ConfigScope scope, UUID scopeId, String action,
                       JsonNode before, JsonNode after) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("key", def.key());
        details.put("scope", scope.name());
        details.put("scopeId", scopeId);
        details.put("sensitive", def.sensitive());
        AuthorizedContext ctx = target.context();
        auditService.record(AuditEvent.builder()
                .tenantId(target.tenantId())
                .organizationId(ctx != null ? ctx.organizationId() : null)
                .companyId(ctx != null ? ctx.companyId() : null)
                .storeId(ctx != null ? ctx.storeId() : null)
                .category(AuditCategory.CONFIGURATION)
                .action(action)
                .entityType("configuration_value")
                .before(before)
                .after(after)
                .details(details)
                .build());
    }

    private ConfigDefinition requireDefinition(String key) {
        return repository.findDefinition(key).orElseThrow(() -> BusinessException.notFound("Configuration key"));
    }

    private Map<String, Map<ConfigScope, JsonNode>> groupValues(ConfigChain chain) {
        Map<String, Map<ConfigScope, JsonNode>> grouped = new HashMap<>();
        for (var v : repository.findValuesForChain(chain)) {
            grouped.computeIfAbsent(v.key(), k -> new EnumMap<>(ConfigScope.class)).put(v.scope(), v.value());
        }
        return grouped;
    }

    private static UUID requireId(UUID id) {
        if (id == null) {
            throw BusinessException.badRequest("SCOPE_ID_REQUIRED", "A scope id is required");
        }
        return id;
    }

    private record Target(UUID tenantId, AuthorizedContext context) {
    }
}
