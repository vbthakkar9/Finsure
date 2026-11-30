package com.finsure.pharmacy.customer.repository;

import com.finsure.pharmacy.customer.entity.Customer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface CustomerRepository extends JpaRepository<Customer, UUID> {

    Optional<Customer> findByIdAndOrganizationId(UUID id, UUID organizationId);

    boolean existsByOrganizationIdAndCode(UUID organizationId, String code);

    Optional<Customer> findFirstByOrganizationIdAndGstin(UUID organizationId, String gstin);

    Optional<Customer> findFirstByOrganizationIdAndMobile(UUID organizationId, String mobile);
}
