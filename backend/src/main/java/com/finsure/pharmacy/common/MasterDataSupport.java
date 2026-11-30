package com.finsure.pharmacy.common;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import com.finsure.configuration.sequence.NumberSequenceService;
import lombok.RequiredArgsConstructor;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Shared plumbing of the pharmacy master data services: the authorized request context, codes
 * numbered per organization with a configurable prefix, and small text helpers.
 */
@Component
@RequiredArgsConstructor
public class MasterDataSupport {

    public static final int MAX_PAGE_SIZE = 100;

    private final CommonAuthorizationService authorizationService;
    private final ConfigurationService configurationService;
    private final NumberSequenceService sequenceService;

    /**
     * The validated header context (organization, optionally a store) in which the current user
     * holds the permission. Organization and tenant ids always come from here, never from the body.
     */
    public AuthorizedContext context(String permission) {
        return authorizationService.requireInRequestContext(permission);
    }

    public boolean can(AuthorizedContext ctx, String permission) {
        return authorizationService.can(ctx, permission);
    }

    /**
     * The requested code (upper-cased, must be unused) or the next free number of the
     * organization's sequence, prefixed with the configured prefix.
     */
    public String code(AuthorizedContext ctx, String sequenceKey, String prefixConfigKey, String requested,
                       Predicate<String> exists, String conflictCode) {
        if (StringUtils.hasText(requested)) {
            String code = requested.trim().toUpperCase(Locale.ROOT);
            if (exists.test(code)) {
                throw BusinessException.conflict(conflictCode, "code", "Code " + code + " is already used");
            }
            return code;
        }
        String prefix = configurationService.getString(prefixConfigKey, ConfigChain.of(ctx.organizationLevel()));
        String code;
        do {
            code = sequenceService.next(ctx.tenantId(), sequenceKey, "ORGANIZATION", ctx.organizationId(), "ALL",
                    prefix == null ? "" : prefix, 5);
        } while (exists.test(code));
        return code;
    }

    public int configInt(AuthorizedContext ctx, String key) {
        return Integer.parseInt(configurationService.getString(key, ConfigChain.of(ctx.organizationLevel())));
    }

    public static void checkVersion(Long current, Long requested, Class<?> type, UUID id) {
        if (requested == null || !requested.equals(current)) {
            throw new ObjectOptimisticLockingFailureException(type, id);
        }
    }

    public static String text(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    public static String upper(String value) {
        return StringUtils.hasText(value) ? value.trim().toUpperCase(Locale.ROOT) : null;
    }

    /** "%term%" for case-insensitive LIKE searches, or null when there is no term. */
    public static String like(String query) {
        if (!StringUtils.hasText(query)) {
            return null;
        }
        String escaped = query.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }

    public static int safeSize(int size) {
        return Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
    }

    public static int safePage(int page) {
        return Math.max(page, 0);
    }

    public static <T> PageResponse<T> page(List<T> items, int page, int size, long total) {
        return new PageResponse<>(items, page, size, total, (int) ((total + size - 1) / size));
    }

    public static void requireActive(String status, String what) {
        if (!"ACTIVE".equals(status)) {
            throw BusinessException.badRequest("INACTIVE_REFERENCE", what + " is inactive");
        }
    }
}
