package com.finsure.pharmacy.customer.entity;

import com.finsure.pharmacy.common.PartyEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/** Customer of the organization, shared by all its stores. */
@Getter
@Setter
@Entity
@Table(name = "customers")
public class Customer extends PartyEntity {

    @Column(name = "customer_type", nullable = false, length = 20)
    private String customerType = "RETAIL";

    @Column(name = "credit_limit", nullable = false, precision = 18, scale = 2)
    private BigDecimal creditLimit = BigDecimal.ZERO;
}
