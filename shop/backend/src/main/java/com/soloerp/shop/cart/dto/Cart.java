package com.soloerp.shop.cart.dto;

import java.time.Instant;
import java.util.List;

/** 본인 장바구니와 ERP 기준 표시 단가, 요청 수량의 현재 예약 가능 여부다. */
public record Cart(List<Line> items, Instant updatedAt) {
    public record Line(String skuId, String productName, int quantity, String unitPrice, boolean reservationAvailable) {
    }
}