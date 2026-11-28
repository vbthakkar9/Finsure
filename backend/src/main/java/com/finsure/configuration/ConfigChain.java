package com.finsure.configuration;

import com.finsure.authorization.AuthorizedContext;

import java.util.UUID;

/**
 * The scope ids participating in resolution. Any of them may be null (e.g. no store selected,
 * or platform-level resolution for settings that are global by nature).
 */
public record ConfigChain(UUID userId, UUID storeId, UUID companyId, UUID organizationId) {

    public static final ConfigChain PLATFORM = new ConfigChain(null, null, null, null);

    public static ConfigChain of(AuthorizedContext ctx) {
        return new ConfigChain(ctx.userId(), ctx.storeId(), ctx.companyId(), ctx.organizationId());
    }

    public UUID idFor(ConfigScope scope) {
        return switch (scope) {
            case USER -> userId;
            case STORE -> storeId;
            case COMPANY -> companyId;
            case ORGANIZATION -> organizationId;
            case PLATFORM -> null;
        };
    }
}
