package com.soloerp.shop.payment.dto;

import java.time.Instant;
import java.util.List;

/** Shop 모의 결제 결과다. ERP 확정 여부는 주문의 연동 상태에서 조회한다. */
public record ShopPayment(String paymentId, String clientPaymentId, String status, String amount, Instant completedAt) {
    public record Page(List<ShopPayment> items, int page, int size, boolean hasNext) {
    }
}