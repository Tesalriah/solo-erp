package com.soloerp.erp.inventory.dto;

import java.time.Instant;

/** 재고 이력의 원인 식별자와 세 가지 수량의 변경 전후 스냅샷이다. */
public record StockHistory(String eventId, String skuId, String locationId, String eventType, String referenceId,
                           Instant occurredAt, Amounts before, Amounts after) {
    public record Amounts(int onHand, int reserved, int defective) {
    }
}
