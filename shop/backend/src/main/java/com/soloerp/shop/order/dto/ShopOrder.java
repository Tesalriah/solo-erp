package com.soloerp.shop.order.dto;

import java.time.Instant;
import java.util.List;

/** 본인 주문의 상태, 확인된 ERP 예약 만료 시각과 주문 당시 품목 스냅샷이다. */
public record ShopOrder(String orderId, String clientOrderId, String status, String integrationStatus,
                        Instant reservationExpiresAt, Instant shippedAt, List<Line> items) {
    /** 금액은 원 단위 문자열이다. 미결제 상태의 paidAmount는 할인 차감 후 결제 예정액이다. */
    public record Line(String externalItemId, String skuId, String productName, int quantity,
                       String unitPrice, String discountAmount, String paidAmount) {
    }

    public record Page(List<ShopOrder> items, int page, int size, boolean hasNext) {
    }
}