package com.soloerp.erp.sales.dto;

import java.time.Instant;
import java.util.List;

/** ERP 처리가 확인된 판매와 예약 참조, 매출 인식·출고 시각을 반환한다. */
public record IntegratedSale(String saleId, String sourceSystem, String externalTransactionId,
                             String reservationId, String locationId, String status, Instant confirmedAt,
                             Instant recognizedAt, Instant shippedAt, List<SaleLine> items) {
}
