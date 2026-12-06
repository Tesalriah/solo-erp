package com.soloerp.erp.catalog.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "product")
public class Product {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 160)
    private String name;

    @Column(name = "category_id", nullable = false)
    private Long categoryId;

    @Column(name = "season_id")
    private Long seasonId;

    @Column(nullable = false)
    private boolean active = true;

    protected Product() {
    }

    public Product(String name, long categoryId, Long seasonId) {
        this.name = name;
        this.categoryId = categoryId;
        this.seasonId = seasonId;
    }

    public Long id() { return id; }
    public String name() { return name; }
    public Long categoryId() { return categoryId; }
    public Long seasonId() { return seasonId; }
    public boolean active() { return active; }

    public void rename(String name) {
        this.name = name;
    }

    public void changeCategory(long categoryId) {
        this.categoryId = categoryId;
    }

    public void changeSeason(Long seasonId) {
        this.seasonId = seasonId;
    }

    public void changeActive(boolean active) {
        this.active = active;
    }
}
