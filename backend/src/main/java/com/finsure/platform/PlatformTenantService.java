package com.finsure.platform;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.common.security.Tokens;
import com.finsure.company.CompanyService;
import com.finsure.company.dto.CompanyDtos.CreateCompanyRequest;
import com.finsure.company.entity.Company;
import com.finsure.config.FinsureProperties;
import com.finsure.notification.NotificationSender;
import com.finsure.notification.NotificationService;
import com.finsure.notification.TemplateRenderer;
import com.finsure.organization.OrganizationService;
import com.finsure.organization.entity.Organization;
import com.finsure.platform.dto.PlatformDtos.CreateTenantRequest;
import com.finsure.platform.dto.PlatformDtos.OrganizationRow;
import com.finsure.platform.dto.PlatformDtos.OwnerDto;
import com.finsure.platform.dto.PlatformDtos.PaymentDto;
import com.finsure.platform.dto.PlatformDtos.PeriodDto;
import com.finsure.platform.dto.PlatformDtos.TenantDetail;
import com.finsure.platform.dto.PlatformDtos.TenantRow;
import com.finsure.security.authentication.AccountSetupService;
import com.finsure.security.session.SessionService;
import com.finsure.store.StoreService;
import com.finsure.store.dto.StoreDtos.StoreDetails;
import com.finsure.subscription.SubscriptionService;
import com.finsure.subscription.SubscriptionState;
import com.finsure.tenant.Tenant;
import com.finsure.tenant.TenantRepository;
import com.finsure.user.entity.User;
import com.finsure.user.entity.UserProfile;
import com.finsure.user.entity.UserStatus;
import com.finsure.user.repository.UserProfileRepository;
import com.finsure.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.sql.Types;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Tenant management for platform administrators. Tenants are created here (there is no public
 * self-registration): tenant, first subscription period, owner account, organization, company and
 * first store in one transaction. A new owner receives a set-password link; an existing account is
 * linked and notified.
 */
@Service
@RequiredArgsConstructor
public class PlatformTenantService {

    private static final SecureRandom RANDOM = new SecureRandom();

    /** Current period (alias cur) and the latest started period (alias lst) of tenant t. */
    private static final String PERIOD_JOINS = """
            LEFT JOIN LATERAL (
                SELECT ts.id, ts.ends_at, p.name AS plan_name FROM tenant_subscriptions ts
                JOIN subscription_plans p ON p.id = ts.plan_id
                WHERE ts.tenant_id = t.id AND """ + SubscriptionService.CURRENT_PERIOD_CONDITION + """

                ORDER BY ts.starts_at DESC LIMIT 1) cur ON TRUE
            LEFT JOIN LATERAL (
                SELECT ts.id, ts.ends_at, p.name AS plan_name FROM tenant_subscriptions ts
                JOIN subscription_plans p ON p.id = ts.plan_id
                WHERE ts.tenant_id = t.id AND ts.starts_at <= now()
                ORDER BY ts.starts_at DESC LIMIT 1) lst ON TRUE
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final PlatformGuard guard;
    private final PlatformCalendar calendar;
    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final UserProfileRepository profileRepository;
    private final PasswordEncoder passwordEncoder;
    private final SubscriptionService subscriptionService;
    private final PlatformSubscriptionService subscriptionAdmin;
    private final OrganizationService organizationService;
    private final CompanyService companyService;
    private final StoreService storeService;
    private final AccountSetupService accountSetupService;
    private final NotificationService notificationService;
    private final NotificationSender notificationSender;
    private final TemplateRenderer templateRenderer;
    private final SessionService sessionService;
    private final AuditService auditService;
    private final FinsureProperties properties;

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public PageResponse<TenantRow> list(String q, String status, String state, Integer expiringWithinDays, int page, int size) {
        guard.require();
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 0);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("q", StringUtils.hasText(q) ? "%" + q.trim().toLowerCase(Locale.ROOT) + "%" : null, Types.VARCHAR)
                .addValue("status", StringUtils.hasText(status) ? status.toUpperCase(Locale.ROOT) : null, Types.VARCHAR)
                .addValue("state", StringUtils.hasText(state) ? state.toUpperCase(Locale.ROOT) : null, Types.VARCHAR)
                .addValue("days", expiringWithinDays, Types.INTEGER)
                .addValue("limit", safeSize).addValue("offset", safePage * safeSize);
        String base = """
                SELECT * FROM (
                    SELECT t.id, t.code, t.name, t.status, t.created_at,
                           COALESCE(cur.plan_name, lst.plan_name) AS plan_name,
                           CASE WHEN cur.id IS NOT NULL THEN 'ACTIVE' WHEN lst.id IS NOT NULL THEN 'ENDED' ELSE 'NONE' END AS state,
                           COALESCE(cur.ends_at, lst.ends_at) AS ends_at, cur.ends_at AS current_ends_at,
                           (SELECT count(*) FROM organizations o WHERE o.tenant_id = t.id AND o.status <> 'CLOSED') AS orgs,
                           (SELECT count(*) FROM stores s WHERE s.tenant_id = t.id AND s.status = 'ACTIVE') AS stores,
                           (SELECT count(DISTINCT om.user_id) FROM organization_members om
                             WHERE om.tenant_id = t.id AND om.status IN ('ACTIVE', 'SUSPENDED')) AS users,
                           (SELECT u.email FROM organizations o JOIN users u ON u.id = o.owner_user_id
                             WHERE o.tenant_id = t.id ORDER BY o.created_at LIMIT 1) AS owner_email
                    FROM tenants t
                    """ + PERIOD_JOINS + """
                ) x
                WHERE (CAST(:q AS varchar) IS NULL OR lower(x.name) LIKE :q OR lower(x.code) LIKE :q OR lower(x.owner_email) LIKE :q)
                  AND (CAST(:status AS varchar) IS NULL OR x.status = :status)
                  AND (CAST(:state AS varchar) IS NULL OR x.state = :state)
                  AND (CAST(:days AS integer) IS NULL OR (x.current_ends_at IS NOT NULL
                       AND x.current_ends_at <= now() + make_interval(days => CAST(:days AS integer))))
                """;
        Long total = jdbc.queryForObject("SELECT count(*) FROM (" + base + ") c", params, Long.class);
        List<TenantRow> items = jdbc.query(base + " ORDER BY x.created_at DESC LIMIT :limit OFFSET :offset", params,
                (rs, i) -> {
                    java.sql.Timestamp ends = rs.getTimestamp("ends_at");
                    java.sql.Timestamp currentEnds = rs.getTimestamp("current_ends_at");
                    return new TenantRow(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                            rs.getString("status"), rs.getTimestamp("created_at").toInstant(), rs.getString("plan_name"),
                            SubscriptionState.valueOf(rs.getString("state")), ends == null ? null : ends.toInstant(),
                            currentEnds == null ? null : calendar.daysUntil(currentEnds.toInstant()),
                            rs.getLong("orgs"), rs.getLong("stores"), rs.getLong("users"), rs.getString("owner_email"));
                });
        long totalItems = total == null ? 0 : total;
        return new PageResponse<>(items, safePage, safeSize, totalItems, (int) ((totalItems + safeSize - 1) / safeSize));
    }

    @Transactional(readOnly = true)
    public TenantDetail get(UUID tenantId) {
        guard.require();
        Tenant tenant = load(tenantId);
        Optional<SubscriptionService.Period> current = subscriptionService.current(tenantId);
        List<PeriodDto> periods = subscriptionService.periods(tenantId).stream()
                .map(p -> new PeriodDto(p.id(), p.planId(), p.planCode(), p.planName(), p.status(), p.startsAt(), p.endsAt(),
                        p.notes(), p.limits(), p.overrides(), current.map(c -> c.id().equals(p.id())).orElse(false),
                        p.createdAt()))
                .toList();
        List<PaymentDto> payments = jdbc.query("""
                        SELECT sp.id, sp.tenant_subscription_id, sp.amount, sp.currency_code, sp.paid_on, sp.method,
                               sp.reference, sp.notes, sp.created_at, COALESCE(pr.full_name, u.email) AS recorded_by
                        FROM subscription_payments sp JOIN users u ON u.id = sp.recorded_by
                        LEFT JOIN user_profiles pr ON pr.user_id = u.id
                        WHERE sp.tenant_id = :tenantId ORDER BY sp.paid_on DESC, sp.created_at DESC""",
                new MapSqlParameterSource("tenantId", tenantId),
                (rs, i) -> new PaymentDto(rs.getObject("id", UUID.class), rs.getObject("tenant_subscription_id", UUID.class),
                        rs.getBigDecimal("amount"), rs.getString("currency_code"), rs.getDate("paid_on").toLocalDate(),
                        rs.getString("method"), rs.getString("reference"), rs.getString("notes"),
                        rs.getString("recorded_by"), rs.getTimestamp("created_at").toInstant()));
        List<OrganizationRow> orgs = jdbc.query("""
                        SELECT o.id, o.name, o.status,
                               (SELECT count(*) FROM companies c WHERE c.organization_id = o.id AND c.status = 'ACTIVE') AS companies,
                               (SELECT count(*) FROM stores s WHERE s.organization_id = o.id AND s.status = 'ACTIVE') AS stores,
                               (SELECT count(*) FROM organization_members om WHERE om.organization_id = o.id
                                 AND om.status IN ('ACTIVE', 'SUSPENDED')) AS members,
                               u.id AS owner_id, u.email AS owner_email, u.status AS owner_status, pr.full_name AS owner_name
                        FROM organizations o JOIN users u ON u.id = o.owner_user_id
                        LEFT JOIN user_profiles pr ON pr.user_id = u.id
                        WHERE o.tenant_id = :tenantId ORDER BY o.created_at""",
                new MapSqlParameterSource("tenantId", tenantId),
                (rs, i) -> new OrganizationRow(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("status"),
                        rs.getLong("companies"), rs.getLong("stores"), rs.getLong("members"),
                        new OwnerDto(rs.getObject("owner_id", UUID.class), rs.getString("owner_email"),
                                rs.getString("owner_name"), rs.getString("owner_status"))));
        return new TenantDetail(tenant.getId(), tenant.getCode(), tenant.getName(), tenant.getStatus(), tenant.getCreatedAt(),
                subscriptionService.summary(tenantId), periods, payments, orgs);
    }

    // ------------------------------------------------------------------ commands

    @Transactional
    public TenantDetail create(CreateTenantRequest request) {
        UUID actor = guard.require();
        subscriptionAdmin.requireActivePlan(request.planId());
        if (request.endDate().isBefore(request.startDate())) {
            throw BusinessException.badRequest("INVALID_PERIOD", "The end date must not be before the start date");
        }
        String email = request.ownerEmail().trim().toLowerCase(Locale.ROOT);
        Optional<User> existing = userRepository.findByEmailIgnoreCase(email);
        if (existing.isPresent() && existing.get().getStatus() != UserStatus.ACTIVE
                && existing.get().getStatus() != UserStatus.PENDING) {
            throw BusinessException.badRequest("ACCOUNT_NOT_ACTIVE", "The owner's existing account is locked or inactive");
        }
        User owner = existing.orElseGet(() -> newPendingUser(email, request.ownerFullName(), request.ownerMobile()));

        String businessName = request.businessName().trim();
        Tenant tenant = new Tenant();
        tenant.setName(businessName);
        tenant.setCode(tenantCode(businessName));
        tenant = tenantRepository.saveAndFlush(tenant);

        UUID periodId = subscriptionService.createPeriod(tenant.getId(), request.planId(), calendar.startOf(request.startDate()),
                calendar.endAfter(request.endDate()), trimToNull(request.notes()), actor);
        if (request.payment() != null) {
            subscriptionAdmin.insertPayment(tenant.getId(), periodId, request.payment(), actor);
        }

        // Plan limits are at least 1, so the first organization, company and store always fit.
        Organization org = organizationService.createInternal(tenant.getId(), businessName, owner.getId(),
                subscriptionService.planModules(request.planId()));
        String companyName = StringUtils.hasText(request.companyName()) ? request.companyName().trim() : businessName;
        Company company = companyService.createInternal(tenant.getId(), org.getId(),
                new CreateCompanyRequest(companyName, companyName, null, null, request.gstin(), null));
        String storeName = StringUtils.hasText(request.storeName()) ? request.storeName().trim() : "Main Store";
        storeService.createInternal(company, new StoreDetails(storeName, null, "RETAIL", null,
                request.drugLicenseNumber(), request.ownerMobile(), null, null, null, request.storeCity(), null,
                request.storeStateCode(), request.storePincode(), false));

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("ownerEmail", email);
        details.put("newOwnerAccount", owner.getStatus() == UserStatus.PENDING);
        details.put("planId", request.planId());
        auditService.record(AuditEvent.builder().tenantId(tenant.getId()).organizationId(org.getId()).actorUserId(actor)
                .category(AuditCategory.SECURITY).action("TENANT_CREATED").entityType("tenant").entityId(tenant.getId())
                .details(details).build());
        notificationService.notifyFromTemplate(owner.getId(), tenant.getId(), org.getId(), "WELCOME",
                Map.of("organizationName", org.getName()), "/onboarding");

        if (owner.getStatus() == UserStatus.PENDING) {
            accountSetupService.issue(owner.getId(), tenant.getId(), tenant.getName(), actor);
        } else {
            String name = profileRepository.findByUserId(owner.getId()).map(UserProfile::getFullName).orElse("");
            TemplateRenderer.Rendered msg = templateRenderer.render("OWNER_ADDED", "EMAIL", null, Map.of(
                    "name", name, "tenantName", tenant.getName(), "loginLink", properties.getFrontend().getBaseUrl() + "/login"));
            notificationSender.sendEmail(owner.getEmail(), msg.subject(), msg.body());
        }
        return get(tenant.getId());
    }

    @Transactional
    public TenantDetail rename(UUID tenantId, String name) {
        UUID actor = guard.require();
        Tenant tenant = load(tenantId);
        String before = tenant.getName();
        tenant.setName(name.trim());
        tenantRepository.saveAndFlush(tenant);
        auditService.record(AuditEvent.builder().tenantId(tenantId).actorUserId(actor).category(AuditCategory.DATA)
                .action("TENANT_RENAMED").entityType("tenant").entityId(tenantId)
                .before(Map.of("name", before)).after(Map.of("name", tenant.getName())).build());
        return get(tenantId);
    }

    /**
     * Suspends a tenant: every member loses access on the next request (the authorization queries
     * require an ACTIVE tenant). Members without any other active membership are signed out.
     */
    @Transactional
    public TenantDetail setSuspended(UUID tenantId, boolean suspended, String reason) {
        UUID actor = guard.require();
        Tenant tenant = load(tenantId);
        if ("CLOSED".equals(tenant.getStatus())) {
            throw BusinessException.badRequest("TENANT_CLOSED", "A closed tenant cannot be changed");
        }
        String target = suspended ? "SUSPENDED" : "ACTIVE";
        if (!target.equals(tenant.getStatus())) {
            tenant.setStatus(target);
            tenantRepository.saveAndFlush(tenant);
            int revoked = 0;
            if (suspended) {
                List<UUID> members = jdbc.queryForList("""
                                SELECT DISTINCT om.user_id FROM organization_members om WHERE om.tenant_id = :tenantId""",
                        new MapSqlParameterSource("tenantId", tenantId), UUID.class);
                for (UUID userId : members) {
                    if (!hasOtherActiveAccess(userId)) {
                        revoked += sessionService.revokeAll(userId, null);
                    }
                }
            }
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("reason", trimToNull(reason));
            details.put("sessionsRevoked", revoked);
            auditService.record(AuditEvent.builder().tenantId(tenantId).actorUserId(actor).category(AuditCategory.SECURITY)
                    .action(suspended ? "TENANT_SUSPENDED" : "TENANT_REACTIVATED").entityType("tenant").entityId(tenantId)
                    .details(details).build());
        }
        return get(tenantId);
    }

    /** Sends a new set-password link to an owner who has not set up the account yet. */
    @Transactional
    public void resendOwnerSetup(UUID tenantId, UUID userId) {
        UUID actor = guard.require();
        Tenant tenant = load(tenantId);
        Boolean owner = jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM organizations WHERE tenant_id = :tenantId AND owner_user_id = :userId)""",
                new MapSqlParameterSource().addValue("tenantId", tenantId).addValue("userId", userId), Boolean.class);
        if (!Boolean.TRUE.equals(owner)) {
            throw BusinessException.notFound("Owner");
        }
        accountSetupService.issue(userId, tenantId, tenant.getName(), actor);
        auditService.record(AuditEvent.builder().tenantId(tenantId).actorUserId(actor).category(AuditCategory.SECURITY)
                .action("OWNER_SETUP_LINK_SENT").entityType("user").entityId(userId).build());
    }

    // ------------------------------------------------------------------ helpers

    private boolean hasOtherActiveAccess(UUID userId) {
        Boolean other = jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM organization_members om
                                       JOIN organizations o ON o.id = om.organization_id AND o.status = 'ACTIVE'
                                       JOIN tenants t ON t.id = o.tenant_id AND t.status = 'ACTIVE'
                                       WHERE om.user_id = :userId AND om.status = 'ACTIVE')
                            OR EXISTS (SELECT 1 FROM users WHERE id = :userId AND is_platform_admin)""",
                new MapSqlParameterSource("userId", userId), Boolean.class);
        return Boolean.TRUE.equals(other);
    }

    private User newPendingUser(String email, String fullName, String mobile) {
        User user = new User();
        user.setEmail(email);
        // Unusable until the owner chooses a password through the setup link.
        user.setPasswordHash(passwordEncoder.encode(Tokens.newToken()));
        user.setStatus(UserStatus.PENDING);
        user = userRepository.saveAndFlush(user);
        UserProfile profile = new UserProfile();
        profile.setUserId(user.getId());
        profile.setFullName(fullName.trim());
        profile.setMobile(StringUtils.hasText(mobile) ? mobile.trim() : null);
        profileRepository.save(profile);
        return user;
    }

    private Tenant load(UUID tenantId) {
        return tenantRepository.findById(tenantId).orElseThrow(() -> BusinessException.notFound("Tenant"));
    }

    private String tenantCode(String name) {
        String slug = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (slug.length() > 40) {
            slug = slug.substring(0, 40);
        }
        if (slug.isEmpty()) {
            slug = "tenant";
        }
        String code;
        do {
            byte[] bytes = new byte[3];
            RANDOM.nextBytes(bytes);
            code = slug + "-" + HexFormat.of().formatHex(bytes);
        } while (tenantRepository.existsByCode(code));
        return code;
    }

    private static String trimToNull(String v) {
        return StringUtils.hasText(v) ? v.trim() : null;
    }
}
