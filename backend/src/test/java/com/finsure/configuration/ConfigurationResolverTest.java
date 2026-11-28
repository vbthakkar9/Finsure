package com.finsure.configuration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigurationResolverTest {

    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private final UUID user = UUID.randomUUID();
    private final UUID store = UUID.randomUUID();
    private final UUID company = UUID.randomUUID();
    private final UUID org = UUID.randomUUID();
    private final ConfigChain fullChain = new ConfigChain(user, store, company, org);

    private static ConfigDefinition def(Set<ConfigScope> scopes, boolean userOverridable) {
        return new ConfigDefinition(UUID.randomUUID(), "k", "PLATFORM", "GENERAL", "K", null, "STRING", null, null,
                null, null, F.textNode("default"), scopes, userOverridable, false, "CONFIG_MANAGE", 0);
    }

    private static Map<ConfigScope, JsonNode> values(Object... pairs) {
        Map<ConfigScope, JsonNode> map = new EnumMap<>(ConfigScope.class);
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((ConfigScope) pairs[i], F.textNode((String) pairs[i + 1]));
        }
        return map;
    }

    @Test
    void fallsBackToDefinitionDefault() {
        ResolvedConfig r = ConfigurationResolver.resolve(def(EnumSet.allOf(ConfigScope.class), true), fullChain, Map.of());
        assertThat(r.value().asText()).isEqualTo("default");
        assertThat(r.source()).isNull();
    }

    @Test
    void mostSpecificScopeWins() {
        var all = values(ConfigScope.PLATFORM, "p", ConfigScope.ORGANIZATION, "o", ConfigScope.COMPANY, "c",
                ConfigScope.STORE, "s", ConfigScope.USER, "u");
        ConfigDefinition d = def(EnumSet.allOf(ConfigScope.class), true);
        assertThat(ConfigurationResolver.resolve(d, fullChain, all).value().asText()).isEqualTo("u");

        all.remove(ConfigScope.USER);
        assertThat(ConfigurationResolver.resolve(d, fullChain, all).source()).isEqualTo(ConfigScope.STORE);
        all.remove(ConfigScope.STORE);
        assertThat(ConfigurationResolver.resolve(d, fullChain, all).source()).isEqualTo(ConfigScope.COMPANY);
        all.remove(ConfigScope.COMPANY);
        assertThat(ConfigurationResolver.resolve(d, fullChain, all).source()).isEqualTo(ConfigScope.ORGANIZATION);
        all.remove(ConfigScope.ORGANIZATION);
        ResolvedConfig platform = ConfigurationResolver.resolve(d, fullChain, all);
        assertThat(platform.source()).isEqualTo(ConfigScope.PLATFORM);
        assertThat(platform.value().asText()).isEqualTo("p");
    }

    @Test
    void userValueIgnoredWhenNotUserOverridable() {
        ConfigDefinition d = def(EnumSet.of(ConfigScope.PLATFORM, ConfigScope.ORGANIZATION, ConfigScope.USER), false);
        ResolvedConfig r = ConfigurationResolver.resolve(d, fullChain,
                values(ConfigScope.USER, "u", ConfigScope.ORGANIZATION, "o"));
        assertThat(r.value().asText()).isEqualTo("o");
    }

    @Test
    void valuesAtDisallowedScopesAreIgnored() {
        ConfigDefinition d = def(EnumSet.of(ConfigScope.PLATFORM, ConfigScope.ORGANIZATION), false);
        ResolvedConfig r = ConfigurationResolver.resolve(d, fullChain,
                values(ConfigScope.STORE, "s", ConfigScope.COMPANY, "c", ConfigScope.ORGANIZATION, "o"));
        assertThat(r.value().asText()).isEqualTo("o");
        assertThat(r.sourceId()).isEqualTo(org);
    }

    @Test
    void scopesMissingFromChainAreSkipped() {
        ConfigDefinition d = def(EnumSet.allOf(ConfigScope.class), true);
        ConfigChain orgOnly = new ConfigChain(null, null, null, org);
        ResolvedConfig r = ConfigurationResolver.resolve(d, orgOnly,
                values(ConfigScope.STORE, "s", ConfigScope.ORGANIZATION, "o"));
        assertThat(r.value().asText()).isEqualTo("o");
    }

    @Test
    void platformChainOnlySeesPlatformValues() {
        ConfigDefinition d = def(EnumSet.allOf(ConfigScope.class), true);
        ResolvedConfig r = ConfigurationResolver.resolve(d, ConfigChain.PLATFORM,
                values(ConfigScope.ORGANIZATION, "o", ConfigScope.PLATFORM, "p"));
        assertThat(r.value().asText()).isEqualTo("p");
    }
}
