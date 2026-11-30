package com.finsure.pharmacy.catalog.entity;

import com.finsure.pharmacy.common.OrganizationOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/** Product category; a category may have one level of sub-categories. */
@Getter
@Setter
@Entity
@Table(name = "product_categories")
public class ProductCategory extends OrganizationOwnedEntity {

    @Column(name = "parent_id")
    private UUID parentId;

    @Column(name = "name", nullable = false, length = 100)
    private String name;
}
