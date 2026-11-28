/**
 * Reserved for the future Hospital Management System module. It is intentionally empty in the
 * pharmacy release: no hospital tables, entities or endpoints exist.
 *
 * <p>Integration rules (see docs/hms-integration.md):
 * <ul>
 *   <li>Hospital code reuses authentication, {@code CommonAuthorizationService}, organizations,
 *       configuration and audit from the common platform.</li>
 *   <li>Hospital permissions are registered under module code {@code HOSPITAL}. They are only
 *       effective for organizations with that module enabled (organization_modules).</li>
 *   <li>Pharmacy and hospital packages never import each other. Integration (e.g. prescription
 *       dispensing, IPD pharmacy billing) goes through explicit service interfaces in a shared
 *       {@code com.finsure.integration} package.</li>
 *   <li>Hospital patients are a separate entity from pharmacy customers, with their own access controls.</li>
 * </ul>
 */
package com.finsure.hospital;
