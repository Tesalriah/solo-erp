package com.soloerp.erp.catalog.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "category")
public class Category extends ReferenceCode {
    protected Category() {
    }

    public Category(String code, String name) {
        super(code, name);
    }
}
