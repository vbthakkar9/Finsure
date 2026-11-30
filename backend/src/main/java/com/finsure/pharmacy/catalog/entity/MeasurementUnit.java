package com.finsure.pharmacy.catalog.entity;

import com.finsure.pharmacy.common.OrganizationOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Unit of measure (tablet, strip, bottle ...). */
@Getter
@Setter
@Entity
@Table(name = "units")
public class MeasurementUnit extends OrganizationOwnedEntity {

    @Column(name = "code", nullable = false, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;
}
