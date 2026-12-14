package com.soloerp.erp.location.entity;

import com.soloerp.erp.catalog.entity.ReferenceCode;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "location")
public class Location extends ReferenceCode {
    @Column(nullable = false, length = 32, updatable = false)
    private String type;

    protected Location() {
    }

    public Location(String code, String name, Type type) {
        super(code, name);
        this.type = type.name();
    }

    public Type type() {
        // 이전 개발 데이터의 본사 유형을 공개 계약의 이름으로 읽는다.
        return "OFFICE".equals(type) ? Type.HEAD_OFFICE : Type.valueOf(type);
    }

    public enum Type {
        HEAD_OFFICE, WAREHOUSE, STORE
    }
}
