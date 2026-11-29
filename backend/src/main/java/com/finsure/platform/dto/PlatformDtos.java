package com.finsure.platform.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.subscription.SubscriptionLimits;
import com.finsure.subscription.SubscriptionState;
import com.finsure.subscription.SubscriptionSummary;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Request and response types of the platform console API. */
public final class PlatformDtos {

    private PlatformDtos() {
    }

    public static final String PAYMENT_METHODS = "UPI|BANK_TRANSFER|CASH|CHEQUE|CARD|OTHER";

    // ------------------------------------------------------------------ tenants

    /**
     * New tenant with its owner, first organization, company and store, and its first subscription
     * period. Dates are calendar days in the platform time zone; the end date is inclusive.
     */
    public record CreateTenantRequest(
            @NotBlank @Size(max = 200) String businessName,
            @NotBlank @Email @Size(max = 254) String ownerEmail,
            @NotBlank @Size(max = 150) String ownerFullName,
            @Pattern(regexp = "^$|^[+0-9 -]{7,20}$", message = "must be a valid phone number") String ownerMobile,
            @Size(max = 200) String companyName,
            @Size(max = 15) String gstin,
            @Size(max = 200) String storeName,
            @Size(max = 100) String storeCity,
            @Pattern(regexp = "^$|^[0-9]{2}$", message = "must be a 2-digit GST state code") String storeStateCode,
            @Pattern(regexp = "^$|^[1-9][0-9]{5}$", message = "must be a 6-digit PIN code") String storePincode,
            @Size(max = 100) String drugLicenseNumber,
            @NotNull UUID planId,
            @NotNull LocalDate startDate,
            @NotNull LocalDate endDate,
            @Size(max = 1000) String notes,
            @Valid PaymentInput payment) {
    }

    public record PaymentInput(
            @NotNull @DecimalMin("0") BigDecimal amount,
            @NotNull LocalDate paidOn,
            @NotBlank @Pattern(regexp = "^(" + PAYMENT_METHODS + ")$") String method,
            @Size(max = 100) String reference,
            @Size(max = 1000) String notes) {
    }

    public record RenameTenantRequest(@NotBlank @Size(max = 200) String name) {
    }

    /** Renewal or plan change. Without a start date the period starts when the current one ends (or today). */
    public record RenewRequest(
            @NotNull UUID planId,
            LocalDate startDate,
            @NotNull LocalDate endDate,
            @Size(max = 1000) String notes,
            @Valid PaymentInput payment) {
    }

    /** Per-tenant overrides on the current period. Null = the plan value applies. */
    public record LimitsRequest(@Min(1) Integer maxOrganizations, @Min(1) Integer maxCompanies, @Min(1) Integer maxStores,
                                @Min(1) Integer maxUsers, @Min(1) Integer storageLimitMb) {
    }

    public record ReasonRequest(@Size(max = 500) String reason) {
    }

    public record TenantRow(UUID id, String code, String name, String status, Instant createdAt, String planName,
                            SubscriptionState subscriptionState, Instant endsAt, Long daysLeft, long organizations,
                            long stores, long users, String ownerEmail) {
    }

    public record OwnerDto(UUID userId, String email, String fullName, String status) {
    }

    public record OrganizationRow(UUID id, String name, String status, long companies, long stores, long members,
                                  OwnerDto owner) {
    }

    public record PeriodDto(UUID id, UUID planId, String planCode, String planName, String status, Instant startsAt,
                            Instant endsAt, String notes, SubscriptionLimits limits, SubscriptionLimits overrides,
                            boolean current, Instant createdAt) {
    }

    public record PaymentDto(UUID id, UUID periodId, BigDecimal amount, String currencyCode, LocalDate paidOn,
                             String method, String reference, String notes, String recordedBy, Instant createdAt) {
    }

    public record TenantDetail(UUID id, String code, String name, String status, Instant createdAt,
                               SubscriptionSummary subscription, List<PeriodDto> periods, List<PaymentDto> payments,
                               List<OrganizationRow> organizations) {
    }

    // ------------------------------------------------------------------ plans

    public record PlanRequest(
            @Pattern(regexp = "^$|^[A-Z][A-Z0-9_]{1,49}$", message = "use capital letters, digits and _") String code,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            @Min(1) Integer maxOrganizations,
            @Min(1) Integer maxCompanies,
            @Min(1) Integer maxStores,
            @Min(1) Integer maxUsers,
            @Min(1) Integer storageLimitMb,
            @NotNull @DecimalMin("0") BigDecimal price,
            @NotBlank @Pattern(regexp = "^(MONTHLY|QUARTERLY|YEARLY)$") String billingPeriod,
            @NotNull List<@NotBlank String> modules,
            boolean active,
            Long version) {
    }

    public record PlanDto(UUID id, String code, String name, String description, Integer maxOrganizations,
                          Integer maxCompanies, Integer maxStores, Integer maxUsers, Integer storageLimitMb,
                          BigDecimal price, String currencyCode, String billingPeriod, boolean active,
                          List<String> modules, long tenantsUsing, long version) {
    }

    public record ModuleOption(String code, String name, boolean core, boolean available) {
    }

    // ------------------------------------------------------------------ users

    public record UserRow(UUID id, String email, String fullName, String status, boolean platformAdmin,
                          Instant lastLoginAt, Instant createdAt, long memberships) {
    }

    public record MembershipDto(UUID tenantId, String tenantName, UUID organizationId, String organizationName,
                                String status, boolean owner) {
    }

    public record UserDetail(UUID id, String email, String fullName, String mobile, String status, boolean platformAdmin,
                             Instant lastLoginAt, Instant createdAt, List<MembershipDto> memberships,
                             List<com.finsure.security.session.SessionInfo> sessions) {
    }

    // ------------------------------------------------------------------ audit

    public record AuditRow(UUID id, Instant createdAt, UUID tenantId, String tenantName, String organizationName,
                           String actorEmail, String category, String action, String entityType, String outcome,
                           JsonNode details, String ipAddress) {
    }

    public record LoginRow(UUID id, Instant createdAt, String email, String eventType, String failureReason,
                           String ipAddress, String userAgent) {
    }

    // ------------------------------------------------------------------ dashboard

    public record MonthAmount(String month, BigDecimal amount) {
    }

    public record ExpiringRow(UUID tenantId, String tenantName, String planName, Instant endsAt, long daysLeft) {
    }

    public record PlatformDashboard(long tenantsActive, long tenantsSuspended, long subscriptionsActive,
                                    long subscriptionsEnded, long subscriptionsNone, long expiringIn7Days,
                                    long expiringIn30Days, long organizations, long stores, long users,
                                    long newTenantsThisMonth, BigDecimal paymentsThisMonth, List<MonthAmount> paymentsByMonth,
                                    List<ExpiringRow> expiring) {
    }
}
