package com.finsure.role;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RoleRepository extends JpaRepository<Role, UUID> {

    @Query("select r from Role r where r.system = true and r.code = :code")
    Optional<Role> findSystemRole(@Param("code") String code);

    @Query("""
            select r from Role r
            where r.status = 'ACTIVE' and (r.system = true or r.organizationId = :orgId)
            order by r.system desc, r.name""")
    List<Role> findAvailableForOrganization(@Param("orgId") UUID organizationId);
}
