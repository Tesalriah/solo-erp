package com.soloerp.erp.sales.dto;

/** 원판매 품목을 식별할 ID와 원화 단가·할인·실결제액을 보존한다. */
public record SaleLine(String externalItemId, String skuId, String productName, int quantity,
                       String unitPrice, String discountAmount, String paidAmount) {
}
