package com.finsure.pharmacy.supplier.entity;

import com.finsure.pharmacy.common.PartyEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Supplier (distributor, stockist, manufacturer) of the organization. */
@Getter
@Setter
@Entity
@Table(name = "suppliers")
public class Supplier extends PartyEntity {

    @Column(name = "contact_person", length = 150)
    private String contactPerson;

    @Column(name = "phone", length = 20)
    private String phone;

    @Column(name = "pan", length = 10)
    private String pan;
}
