package com.finsure.authorization;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RoleGrantPolicyTest {

    @Test
    void organizationRolesMayHoldEveryPermissionLevel() {
        assertThat(RoleGrantPolicy.grantableAt("ORGANIZATION", "ORGANIZATION")).isTrue();
        assertThat(RoleGrantPolicy.grantableAt("COMPANY", "ORGANIZATION")).isTrue();
        assertThat(RoleGrantPolicy.grantableAt("STORE", "ORGANIZATION")).isTrue();
    }

    @Test
    void companyRolesMayNotHoldOrganizationPermissions() {
        assertThat(RoleGrantPolicy.grantableAt("ORGANIZATION", "COMPANY")).isFalse();
        assertThat(RoleGrantPolicy.grantableAt("COMPANY", "COMPANY")).isTrue();
        assertThat(RoleGrantPolicy.grantableAt("STORE", "COMPANY")).isTrue();
    }

    @Test
    void storeRolesMayOnlyHoldStorePermissions() {
        assertThat(RoleGrantPolicy.grantableAt("ORGANIZATION", "STORE")).isFalse();
        assertThat(RoleGrantPolicy.grantableAt("COMPANY", "STORE")).isFalse();
        assertThat(RoleGrantPolicy.grantableAt("STORE", "STORE")).isTrue();
    }

    @Test
    void unknownRoleLevelGrantsNothing() {
        assertThat(RoleGrantPolicy.grantableAt("STORE", "PLATFORM")).isFalse();
    }
}
