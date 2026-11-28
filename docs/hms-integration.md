# Future Hospital (HMS) Integration

The hospital module is **not implemented**. No hospital tables, entities or endpoints exist. This
document fixes the extension points so HMS can be added without restructuring pharmacy.

## What is shared

| Concern | Reused as-is |
|---|---|
| Authentication | session cookie + `SessionAuthenticationFilter` |
| Authorization | `CommonAuthorizationService`; hospital permissions are rows in `permissions` with `module_code = 'HOSPITAL'` / `'LABORATORY'` |
| Users, organizations, memberships | same tables. A doctor can be a member of the same organization as the pharmacy |
| Configuration | same engine. Hospital keys use a `hospital.*` prefix and `module_code = 'HOSPITAL'` |
| Module activation | `module_definitions` (HOSPITAL, LABORATORY seeded with `is_available = false`), `subscription_plan_modules`, `organization_modules` |
| Audit, notifications, attachments, import/export jobs | same tables |

A permission only takes effect when its module is enabled for the organization. That is enforced
in the authorization SQL, so turning on `HOSPITAL` for a customer is a data change.

## Where hospital entities will attach

* A **hospital facility** will be a sibling of `stores` under `companies` (`hospitals` table with
  `tenant_id`, `organization_id`, `company_id`, the same composite foreign keys), with
  `user_hospital_roles` / `hospital_members` mirroring the store pattern. `ScopeType` and the
  authorization CTE gain a HOSPITAL branch.
* A hospital pharmacy is simply a `store` with `store_type = 'HOSPITAL_PHARMACY'` (already supported).
* New tables go in new Flyway migrations (`V100__hospital_*.sql` range). Pharmacy tables are not altered.

## Rules

1. **Patients are not customers.** `patients` will be a separate entity with its own
   access controls (clinical permissions, consent, audit of every read). A pharmacy `customer`
   may hold an optional reference to a patient, never the reverse coupling.
2. `com.finsure.pharmacy..` and `com.finsure.hospital..` never import each other.
3. Integration uses explicit interfaces in `com.finsure.integration`, for example:

```java
/** Implemented by pharmacy, called by hospital (IPD / OPD prescriptions). */
public interface PrescriptionDispensingPort {
    DispenseResult dispense(DispenseRequest request); // store, items, patient reference, encounter id
}

/** Implemented by hospital, called by pharmacy when billing an inpatient. */
public interface InpatientBillingPort {
    void postPharmacyCharges(EncounterChargeRequest request);
}
```

4. Calls between modules pass an `AuthorizedContext` and are re-authorized by the callee.
5. Consolidated dashboards (Phase 3 platform) read from module-specific query services and
   never join across module tables directly.
