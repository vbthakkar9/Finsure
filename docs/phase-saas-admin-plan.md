# Plan: Platform Administration (super admin), brought forward from spec Phase 10

Status: **implemented** (see `docs/phase-saas-admin-report.md`) · Prepared: 2026-11-29 · Baseline: commit `40f0f9e` (Phase 3)

## 1. Goal and decisions

The product owner asked for super admin functionality before Phase 4 (pharmacy master data), with
three decisions:

1. **No trials, no public sign-up.** Platform administrators create tenants (owner, business, first
   store, plan and period). New owners choose their password from an emailed link.
2. **Read-only after a subscription ends.** No grace period: staff can sign in and view data, every
   change is refused until a platform administrator renews.
3. **Manual renewals.** A platform administrator records each period and payment (amount, date,
   method, reference). No payment gateway.

| Spec Phase 10 item | Delivered as |
|---|---|
| Subscription plans | plan management (limits, price, billing period, modules, active flag) |
| Tenant management | create, list/search/filter, detail, rename, suspend/reactivate, resend owner setup link |
| Usage limits | plan limits, per-tenant overrides on the current period, usage against limits |
| Feature access | plan modules; a plan change switches off modules outside the new plan |
| Renewal management | subscription periods, recorded payments, cancellation, daily renewal reminders, read-only mode |
| Platform dashboard | tenants and subscription states, expiring periods, totals, payments per month |

Also: platform user support (lookup, lock/unlock, reset link, sessions), platform administrator
management, platform-wide audit and sign-in logs.

## 2. Business rules

* Subscription periods of a tenant must not overlap; a renewal without a start date starts when
  the current period ends (or now when it has ended). Dates are calendar days in the platform time
  zone, the last day inclusive.
* The current period is the one covering now with status TRIAL, ACTIVE or PAST_DUE. Without one the
  tenant is read-only: only `is_read_only` permissions stay effective; writes answer 402
  `SUBSCRIPTION_ENDED`.
* Cancelling ends the current period immediately. Payments cannot be edited or deleted.
* Owners are reminded in-app and by email at the `subscription.reminder_days` thresholds
  (default 15, 7, 1) and once when the period has ended; never for a period that already has a
  follow-up period.
* Suspending a tenant blocks all members at once; locking a user ends their sessions.
* Nobody can lock themselves or remove their own platform administration; the last active platform
  administrator cannot be removed or locked.

## 3. Architecture, database, API, screens

See the report: `platform` package (`/api/v1/platform/**`), `SubscriptionService` periods and
state, read-only rule in `AuthorizationRepository`, `AccountSetupService`,
`SubscriptionReminderService` (scheduled), V11 migration, console UI (`PlatformLayout`).
