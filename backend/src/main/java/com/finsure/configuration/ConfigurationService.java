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
import com.finsure.configuration.dto.ConfigAdminDtos.AdminItem;
import com.finsure.configuration.dto.ConfigAdminDtos.ChainLevel;
import com.finsure.configuration.dto.ConfigAdminDtos.ChainView;
import com.finsure.configuration.dto.ConfigAdminDtos.HistoryEntry;
import com.finsure.configuration.dto.ConfigAdminDtos.ScopeView;
import com.finsure.configuration.dto.ConfigValueDto;
import com.finsure.configuration.dto.EffectiveConfigDto;
import com.finsure.organization.ModuleAccess;
import com.finsure.security.principal.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Configuration engine: definitions, scoped overrides and inheritance-based resolution.
 * Values are always read from the database (no cache), so changes apply immediately.
 *
 * <p>Settings belong to a module. Settings of modules that are not enabled for the organization
 * are hidden from reads and cannot be written (core modules are always enabled).
 */
@Service
@RequiredArgsConstructor
public class ConfigurationService {

    static final String AUDIT_SWITCH = "audit.configuration_changes_enabled";
    /** expectedVersion sent by clients when no override existed at the level. */
    static final long NO_OVERRIDE = -1L;

    private final ConfigurationRepository repository;
    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final AuditService auditService;
    private final ModuleAccess moduleAccess;

    // ---------------------------------------------------------------- reads

    public List<ConfigDefinition> definitions() {
        return repository.findAllDefinitions();
    }

    /** All effective values for a chain, in definition order (settings of disabled modules omitted). */
    @Transactional(readOnly = true)
    public List<EffectiveConfigDto> effective(ConfigChain chain) {
        Map<String, Map<ConfigScope, JsonNode>> values = groupValues(chain);
        return definitionsFor(chain.organizationId()).stream()
                .map(def -> EffectiveConfigDto.of(def, ConfigurationResolver.resolve(def, chain,
                        values.getOrDefault(def.key(), Map.of()))))
                .toList();
    }

    @Transactional(readOnly = true)
    public ResolvedConfig resolve(String key, ConfigChain chain) {
        ConfigDefinition def = requireDefinition(key);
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

    // ---------------------------------------------------------------- administration reads

    /**
     * Effective configuration as seen at an explicit level, independent of the context the
     * client has selected. Requires CONFIG_VIEW at that level (platform administrator for PLATFORM).
     * User preferences are not part of this view.
     */
    @Transactional(readOnly = true)
    public ScopeView view(ConfigScope scope, UUID scopeId) {
        Target target = authorizeAdmin(scope, scopeId, "CONFIG_VIEW");
        ConfigChain chain = target.chain();
        Map<String, Map<ConfigScope, JsonNode>> values = groupValues(chain);
        Map<String, ConfigurationRepository.StoredValue> here = new HashMap<>();
        repository.findValuesAtScope(scope, scopeId).forEach(v -> here.put(v.key(), v));
        Map<String, Boolean> permissionCache = new HashMap<>();
        Predicate<String> canEdit = permission -> target.context() == null
                || permissionCache.computeIfAbsent(permission, p -> authorizationService.can(target.context(), p));

        List<AdminItem> items = definitionsFor(chain.organizationId()).stream().map(def -> {
            ResolvedConfig r = ConfigurationResolver.resolve(def, chain, values.getOrDefault(def.key(), Map.of()));
            ConfigurationRepository.StoredValue stored = here.get(def.key());
            boolean settable = def.allows(scope);
            return new AdminItem(def.key(), def.moduleCode(), def.category(), def.name(), def.description(),
                    def.dataType(), def.allowedValues(), def.minValue(), def.maxValue(),
                    def.allowedScopes().stream().sorted().toList(), def.userOverridable(), def.sensitive(),
                    def.defaultValue(), r.value(), r.source(), r.sourceId(), settable, stored != null,
                    stored != null ? stored.version() : null, settable && canEdit.test(def.requiredPermission()));
        }).toList();
        return new ScopeView(scope, scopeId, repository.scopeName(scope, scopeId), items);
    }

    /** Value stored at each level of the chain above (and including) the viewed level. */
    @Transactional(readOnly = true)
    public ChainView chain(String key, ConfigScope scope, UUID scopeId) {
        ConfigDefinition def = requireDefinition(key);
        Target target = authorizeAdmin(scope, scopeId, "CONFIG_VIEW");
        requireModule(target, def);
        ConfigChain chain = target.chain();
        List<ConfigurationRepository.StoredValue> stored = repository.findValuesForChain(chain).stream()
                .filter(v -> v.key().equals(key) && v.scope() != ConfigScope.USER).toList();
        Map<ConfigScope, JsonNode> byScope = new EnumMap<>(ConfigScope.class);
        stored.forEach(v -> byScope.put(v.scope(), v.value()));
        ResolvedConfig resolved = ConfigurationResolver.resolve(def, chain, byScope);
        Map<UUID, String> names = repository.userNames(stored.stream().map(ConfigurationRepository.StoredValue::updatedBy)
                .filter(Objects::nonNull).collect(java.util.stream.Collectors.toSet()));

        List<ChainLevel> levels = new ArrayList<>();
        for (ConfigScope level : List.of(ConfigScope.PLATFORM, ConfigScope.ORGANIZATION, ConfigScope.COMPANY, ConfigScope.STORE)) {
            UUID id = chain.idFor(level);
            if (level != ConfigScope.PLATFORM && id == null) {
                continue;
            }
            var value = stored.stream().filter(v -> v.scope() == level).findFirst();
            levels.add(new ChainLevel(level, id, repository.scopeName(level, id), def.allows(level),
                    value.map(ConfigurationRepository.StoredValue::value).orElse(null),
                    value.map(ConfigurationRepository.StoredValue::updatedAt).orElse(null),
                    value.map(v -> names.get(v.updatedBy())).orElse(null),
                    resolved.source() == level));
        }
        return new ChainView(key, def.name(), def.defaultValue(), resolved.value(), resolved.source(), levels);
    }

    /**
     * Configuration change history. Without a key: changes made at exactly the viewed level.
     * With a key: changes of that key at every level of the chain (platform rows only for
     * platform administrators).
     */
    @Transactional(readOnly = true)
    public List<HistoryEntry> history(ConfigScope scope, UUID scopeId, String key, int page, int size) {
        Target target = authorizeAdmin(scope, scopeId, "CONFIG_VIEW");
        if (key != null) {
            requireModule(target, requireDefinition(key));
        }
        List<ConfigurationRepository.ScopeRef> levels = new ArrayList<>();
        if (key == null) {
            levels.add(new ConfigurationRepository.ScopeRef(scope, scopeId));
        } else {
            ConfigChain chain = target.chain();
            if (isPlatformAdmin()) {
                levels.add(new ConfigurationRepository.ScopeRef(ConfigScope.PLATFORM, null));
            }
            for (ConfigScope level : List.of(ConfigScope.ORGANIZATION, ConfigScope.COMPANY, ConfigScope.STORE)) {
                if (chain.idFor(level) != null) {
                    levels.add(new ConfigurationRepository.ScopeRef(level, chain.idFor(level)));
                }
            }
        }
        int limit = Math.min(Math.max(size, 1), 100);
        Map<String, String> settingNames = new HashMap<>();
        repository.findAllDefinitions().forEach(d -> settingNames.put(d.key(), d.name()));
        Map<String, String> scopeNames = new HashMap<>();
        return repository.history(levels, key, limit, Math.max(page, 0) * limit).stream()
                .map(h -> new HistoryEntry(h.id(), h.at(), h.action(), h.key(), settingNames.get(h.key()), h.scope(),
                        h.scopeId(), scopeNames.computeIfAbsent(h.scope() + ":" + h.scopeId(),
                                k -> repository.scopeName(h.scope(), h.scopeId())),
                        h.before(), h.after(), h.actorName()))
                .toList();
    }

    // ---------------------------------------------------------------- writes

    @Transactional
    public ConfigValueDto setValue(ConfigScope scope, UUID scopeId, String key, JsonNode value) {
        return setValue(scope, scopeId, key, value, null);
    }

    /**
     * Stores an override. With {@code expectedVersion} the write fails with 409 CONFIG_CONFLICT
     * when someone else changed the override at this level since it was read.
     */
    @Transactional
    public ConfigValueDto setValue(ConfigScope scope, UUID scopeId, String key, JsonNode value, Long expectedVersion) {
        ConfigDefinition def = requireDefinition(key);
        if (!def.allows(scope)) {
            throw BusinessException.badRequest("SCOPE_NOT_ALLOWED",
                    def.name() + " cannot be set at " + scope.name().toLowerCase() + " level");
        }
        Target target = authorize(scope, scopeId, def.requiredPermission());
        requireModule(target, def);
        ConfigValueValidator.validate(def, value);

        UUID actor = SecurityUtils.currentUserId();
        var existing = repository.findValue(def.id(), scope, scopeId);
        checkVersion(expectedVersion, existing.map(ConfigurationRepository.StoredValue::version).orElse(null));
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
        removeValue(scope, scopeId, key, null);
    }

    @Transactional
    public void removeValue(ConfigScope scope, UUID scopeId, String key, Long expectedVersion) {
        ConfigDefinition def = requireDefinition(key);
        Target target = authorize(scope, scopeId, def.requiredPermission());
        requireModule(target, def);
        var existing = repository.findValue(def.id(), scope, scopeId)
                .orElseThrow(() -> BusinessException.notFound("Configuration override"));
        checkVersion(expectedVersion, existing.version());
        repository.delete(existing.id());
        audit(target, def, scope, scopeId, "CONFIG_REMOVE", existing.value(), null);
    }

    // ---------------------------------------------------------------- internals

    private List<ConfigDefinition> definitionsFor(UUID organizationId) {
        List<ConfigDefinition> all = repository.findAllDefinitions();
        if (organizationId == null) {
            return all;
        }
        Set<String> enabled = moduleAccess.enabledModules(organizationId);
        return all.stream().filter(d -> enabled.contains(d.moduleCode())).toList();
    }

    private void requireModule(Target target, ConfigDefinition def) {
        AuthorizedContext ctx = target.context();
        if (ctx != null && !moduleAccess.isModuleEnabled(ctx.organizationId(), def.moduleCode())) {
            throw BusinessException.badRequest("MODULE_DISABLED",
                    def.name() + " belongs to a module that is not enabled for this organization");
        }
    }

    static void checkVersion(Long expected, Long actual) {
        if (expected == null) {
            return;
        }
        boolean matches = actual == null ? expected == NO_OVERRIDE : expected.equals(actual);
        if (!matches) {
            throw BusinessException.conflict("CONFIG_CONFLICT",
                    "This setting was changed by someone else. Reload to see the current value.");
        }
    }

    /** Authorization for administration reads: no USER level; the chain excludes user preferences. */
    private Target authorizeAdmin(ConfigScope scope, UUID scopeId, String permission) {
        if (scope == ConfigScope.USER) {
            throw BusinessException.badRequest("INVALID_SCOPE", "Use /me/preferences for personal preferences");
        }
        return authorize(scope, scopeId, permission);
    }

    private Target authorize(ConfigScope scope, UUID scopeId, String permission) {
        UUID userId = SecurityUtils.currentUserId();
        switch (scope) {
            case PLATFORM -> {
                if (!isPlatformAdmin()) {
                    throw new AccessDeniedException("Platform administrator required");
                }
                return new Target(null, null, ConfigChain.PLATFORM);
            }
            case USER -> {
                if (!userId.equals(scopeId)) {
                    throw new AccessDeniedException("User preferences can only be changed by the user");
                }
                return new Target(null, null, new ConfigChain(userId, null, null, null));
            }
            case ORGANIZATION -> {
                AuthorizedContext ctx = contextResolver.forOrganization(userId, requireId(scopeId))
                        .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.ORGANIZATION, scopeId));
                authorizationService.require(ctx, permission);
                return Target.of(ctx);
            }
            case COMPANY -> {
                AuthorizedContext ctx = contextResolver.forCompany(userId, requireId(scopeId))
                        .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.COMPANY, scopeId));
                authorizationService.require(ctx, permission);
                return Target.of(ctx);
            }
            case STORE -> {
                AuthorizedContext ctx = contextResolver.forStore(userId, requireId(scopeId))
                        .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.STORE, scopeId));
                authorizationService.require(ctx, permission);
                return Target.of(ctx);
            }
            default -> throw new IllegalStateException();
        }
    }

    private boolean isPlatformAdmin() {
        return authorizationService.isPlatformAdmin(SecurityContextHolder.getContext().getAuthentication());
    }

    /**
     * Sensitive settings are always audited. Other settings are audited while
     * {@value #AUDIT_SWITCH} resolves to true for the changed level's organization.
     */
    private boolean auditEnabled(Target target, ConfigDefinition def) {
        if (def.sensitive()) {
            return true;
        }
        AuthorizedContext ctx = target.context();
        ConfigChain chain = ctx == null ? ConfigChain.PLATFORM
                : new ConfigChain(null, ctx.storeId(), ctx.companyId(), ctx.organizationId());
        return getBoolean(AUDIT_SWITCH, chain);
    }

    private void audit(Target target, ConfigDefinition def, ConfigScope scope, UUID scopeId, String action,
                       JsonNode before, JsonNode after) {
        if (!auditEnabled(target, def)) {
            return;
        }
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

    /** Authorized write/read target. chain = the levels that apply at the target (no user level for org scopes). */
    private record Target(UUID tenantId, AuthorizedContext context, ConfigChain chain) {
        static Target of(AuthorizedContext ctx) {
            return new Target(ctx.tenantId(), ctx,
                    new ConfigChain(null, ctx.storeId(), ctx.companyId(), ctx.organizationId()));
        }
    }
}
