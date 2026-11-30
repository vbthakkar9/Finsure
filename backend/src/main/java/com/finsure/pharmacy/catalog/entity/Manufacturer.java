package com.finsure.pharmacy.catalog.entity;

import com.finsure.pharmacy.common.OrganizationOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "manufacturers")
public class Manufacturer extends OrganizationOwnedEntity {

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "short_name", length = 50)
    private String shortName;
}
