package com.soloerp.erp.reservation.dto;

import java.time.Instant;
import java.util.List;

/** 예약의 공개 코드, 처리 상태와 SKU별 수량을 반환한다. */
public record ReservationResponse(String reservationId, String reservationRequestId, String externalTransactionId,
                                  String locationId, String status, List<Line> items, Instant createdAt,
                                  Instant expiresAt) {
    public record Line(String skuId, int quantity) {
    }
}
