# Phase 10 Report: SaaS Administration (real email)

**Date:** 2026-12-06. **State:** implemented and verified, not committed (Phases 5–7 and 9 are also
uncommitted).

## Scope

Most of spec Phase 10 was delivered earlier as Platform Administration
(`docs/phase-saas-admin-report.md`): subscription plans, tenant management, store and user limits,
feature access by module, renewals with read-only mode, and the platform dashboard.

For the remaining gaps, the user chose:

* **Real email (SMTP):** done in this phase. It fixes blocker B1 in `docs/improvement-report.md`.
* **Not now:** tenant data export, tenant deletion, the platform usage report, and new plan limits
  (products, bills per month, storage). `storage_limit_mb` is still not enforced.

## What changed

**Before.** `LoggingNotificationSender` was the only sender. Every email (password setup, password
reset, invitation, renewal reminder) was written at WARN level, with its working link, to
`logs/finsure.log`, and nothing was ever delivered.

**Now:**

* **Outbox.** `NotificationSender.sendEmail` queues an `email_outbox` row in the caller's transaction,
  so a rolled-back operation sends nothing. The five callers are unchanged.
* **Delivery.** `EmailDispatcher` sends after commit (an immediate nudge, plus a 10-second poll).
  * Rows are claimed with `FOR UPDATE SKIP LOCKED`, so several instances are safe.
  * Sending happens outside any transaction: a slow or down mail server never blocks a request.
  * **Retries:** after 1 min, 5 min, 30 min, 2 h and 6 h. After 6 attempts the email is FAILED.
  * Rows stuck in SENDING for 10 minutes (after a crash) are requeued.
  * Finished rows are deleted after 30 days, because their bodies contain secret links.
* **Transports** (`finsure.mail.transport`):
  * **`smtp`:** Spring Mail with STARTTLS, plain text UTF-8 and 10 s timeouts. It logs only the
    recipient. The prod profile uses it by default and refuses to start without
    `FINSURE_SMTP_HOST` and `FINSURE_MAIL_FROM`.
  * **`log`:** the development default. It writes the whole email to the log, which the e2e tests
    read, and warns at startup.
* **Platform console → Emails** (`/platform/emails`):
  * the transport in use, with a warning in log mode;
  * counts by status;
  * a searchable, filterable list that never shows email bodies, with **Send again** for failed or
    cancelled emails and **Cancel** for waiting ones;
  * **Send test email**, sent immediately with the SMTP error shown if it fails.
  * Resend, cancel and test are audited (`EMAIL_RESENT`, `EMAIL_CANCELLED`, `EMAIL_TEST_SENT`).
  * The platform dashboard shows an alert when emails have failed.
* The mail health indicator is off, so a mail outage does not mark the application down.

## Database (V13)

The `email_outbox` table has these columns:

* recipient, subject, body
* status: PENDING, SENDING, SENT, FAILED or CANCELLED
* attempts, next_attempt_at, last_error, sent_at
* an optional tenant

Indexes cover due rows, creation time and recipient.

## API (`/api/v1/platform/emails`, platform administrators only)

| Endpoint | Purpose |
|---|---|
| `GET /status` | Transport, host, sender, retry and retention settings, counts by status |
| `GET ?status&q&page&size` | Outbox list (no bodies) |
| `POST /{id}/resend` | FAILED or CANCELLED → PENDING with attempts reset |
| `POST /{id}/cancel` | PENDING → CANCELLED |
| `POST /test {to}` | Sends a test email now and returns `{sent, error}` |

`GET /platform/dashboard` now also returns `failedEmails`.

## Configuration

| Variable | Default |
|---|---|
| `FINSURE_MAIL_TRANSPORT` | `smtp` with the prod profile, `log` otherwise |
| `FINSURE_SMTP_HOST`, `FINSURE_SMTP_PORT` | -, 587 |
| `FINSURE_SMTP_USERNAME`, `FINSURE_SMTP_PASSWORD` | - |
| `FINSURE_SMTP_STARTTLS`, `FINSURE_SMTP_AUTH` | true, true |
| `FINSURE_MAIL_FROM`, `FINSURE_MAIL_FROM_NAME`, `FINSURE_MAIL_REPLY_TO` | -, Finsure, - |

`finsure.mail.max-attempts` (6) and `finsure.mail.retention-days` (30) are set in `application.properties`.

The deploy files now include these settings:

* the Linux env example;
* the Windows service XML (put the SMTP password in a machine environment variable);
* `deploy/linux/INSTALL.md` §5a (SPF/DKIM and the test email) and the Windows guide.

## Files

* **Backend:**
  * `notification/OutboxNotificationSender` (replaces the deleted `LoggingNotificationSender`)
  * `notification/mail/{FinsureMailProperties, OutgoingEmail, EmailTransport, SmtpEmailTransport, LogEmailTransport, EmailTransportConfig, EmailDispatcher}`
  * `platform/{PlatformEmailService, PlatformEmailController}`
  * `PlatformInsightService` (failed-email count)
  * `V13__email_outbox.sql`
  * `build.gradle`: `spring-boot-starter-mail`, and `greenmail-junit5` 2.1.3 at test scope
  * `application.properties` and `application-prod.properties`
  * test `application-test.properties`: `finsure.mail.dispatch-enabled=false`, so tests trigger delivery themselves
* **Frontend:**
  * `pages/platform/PlatformEmailsPage.tsx`
  * the route, the console nav item "Emails", the dashboard alert, and the API and types
* **E2E:** `e2e/helpers.ts` `emailedLink` now polls the log for up to 15 s, because delivery is
  asynchronous; the callers await it.

## Tests

| Suite | Before | After | Result |
|---|---|---|---|
| Backend (`./gradlew clean build`) | 179 | 187 | all pass |
| Frontend unit (Vitest) | 92 | 95 | all pass; `tsc` and `npm run build` clean |
| Playwright (JAR on 8081 with V13, preview on 4173) | 9 | 9 | all pass |

The first Playwright run after the JVM started timed out in two specs, as in earlier phases; both
passed when rerun, and the full suite then passed.

* **`EmailOutboxIT`** (a GreenMail SMTP server):
  * a queued email is delivered with the right subject, sender name and address, and link;
  * the SMTP path logs no token;
  * a rolled-back transaction queues nothing;
  * failures back off by 1 and then 5 minutes, are not retried early, and become FAILED; a resend
    then delivers;
  * a stuck row is requeued, while a fresh claim is left alone;
  * cleanup respects retention;
  * SMTP without a host or sender is refused.
* **`PlatformEmailIT`:**
  * non-admins get 403;
  * the list contains no bodies or tokens;
  * the status and search filters work, and an unknown status is refused;
  * the status counts and the dashboard's `failedEmails` are correct;
  * resend, cancel and the test email work, with their conflicts (409), a missing email (404), and
    audit rows.
* **Vitest:** the log-mode warning and the failure list, Send again, and the test-email error.
* **In the e2e run,** the platform API showed 22 emails queued and sent, none failed.

## Known issues and notes

* **No real SMTP server was used here.** SMTP was tested against GreenMail. After installing, use
  **Send test email** with the real provider and check SPF/DKIM.
* **Emails are plain text.** There are no HTML templates yet.
* **The outbox has no tenant id.** The tenant column exists, but the five callers don't pass a
  tenant yet, so the console lists all emails without a tenant filter.
* **A test email is sent directly and isn't stored in the outbox.**
* **Dropped Phase 10 items:** tenant data export, tenant deletion, the usage report and the extra
  plan limits. They can be done later.

## Next

Phase 8 (accounting and GST) is deferred. Phase 11 (production readiness) remains, and so do the
other "Now" items in `docs/improvement-report.md`:

* nginx headers and binding the app to localhost;
* POS retry and double-click safety;
* per-request caching of permissions and settings;
* search indexes and log/token cleanup;
* error boundaries.
