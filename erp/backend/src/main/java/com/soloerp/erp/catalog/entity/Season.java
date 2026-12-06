package com.soloerp.erp.catalog.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "season")
public class Season extends ReferenceCode {
    protected Season() {
    }

    public Season(String code, String name) {
        super(code, name);
    }
}
