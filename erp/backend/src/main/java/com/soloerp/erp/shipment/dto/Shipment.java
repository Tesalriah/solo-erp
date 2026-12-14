package com.soloerp.erp.shipment.dto;

import java.time.Instant;
import java.util.List;

/** 확정된 온라인 출고의 공개 식별자와 전량 출고한 SKU별 수량을 반환한다. */
public record Shipment(String shipmentId, String reservationId, String externalTransactionId,
                       String locationId, Instant shippedAt, List<Item> items) {
    public record Item(String skuId, int quantity) {
    }
}
