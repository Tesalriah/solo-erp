package com.soloerp.erp.catalog.entity;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "product_variant")
public class ProductSku {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "product_id", nullable = false, updatable = false)
    private Long productId;

    @Column(name = "sku_code", nullable = false, length = 64, updatable = false)
    private String skuCode;

    @Column(nullable = false, length = 160, updatable = false)
    private String color;

    @Column(nullable = false, length = 160, updatable = false)
    private String size;

    @Column(length = 64)
    private String barcode;

    @Column(name = "purchase_cost", nullable = false, precision = 15, scale = 0)
    private BigDecimal purchaseCost;

    @Column(name = "base_price", nullable = false, precision = 15, scale = 0)
    private BigDecimal basePrice;

    @Column(nullable = false)
    private boolean active = true;

    protected ProductSku() {
    }

    public ProductSku(long productId, String skuCode, String color, String size, String barcode,
                      BigDecimal purchaseCost, BigDecimal basePrice) {
        this.productId = productId;
        this.skuCode = skuCode;
        this.color = color;
        this.size = size;
        this.barcode = barcode;
        this.purchaseCost = purchaseCost;
        this.basePrice = basePrice;
    }

    public Long productId() { return productId; }
    public String skuCode() { return skuCode; }
    public String color() { return color; }
    public String size() { return size; }
    public String barcode() { return barcode; }
    public BigDecimal purchaseCost() { return purchaseCost; }
    public BigDecimal basePrice() { return basePrice; }
    public boolean active() { return active; }

    public void changeBarcode(String barcode) {
        this.barcode = barcode;
    }

    public void changePurchaseCost(BigDecimal purchaseCost) {
        this.purchaseCost = purchaseCost;
    }

    public void changeBasePrice(BigDecimal basePrice) {
        this.basePrice = basePrice;
    }

    public void changeActive(boolean active) {
        this.active = active;
    }
}
