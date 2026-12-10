package com.soloerp.erp.catalog.entity;

import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

/** 카테고리·시즌·거래처가 공유하는 코드 기준정보 매핑이다. */
@MappedSuperclass
public abstract class ReferenceCode {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64, updatable = false)
    private String code;

    @Column(nullable = false, length = 160)
    private String name;

    @Column(nullable = false)
    private boolean active = true;

    protected ReferenceCode() {
    }

    protected ReferenceCode(String code, String name) {
        this.code = code;
        this.name = name;
    }

    public Long id() { return id; }
    public String code() { return code; }
    public String name() { return name; }
    public boolean active() { return active; }

    public void rename(String name) {
        this.name = name;
    }

    public void changeActive(boolean active) {
        this.active = active;
    }
}
