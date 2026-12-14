package com.soloerp.erp.catalog.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "supplier")
public class Supplier extends ReferenceCode {
    protected Supplier() {
    }

    public Supplier(String code, String name) {
        super(code, name);
    }
}
