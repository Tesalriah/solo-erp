package com.soloerp.erp.returns.dto;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** ERP 반품 ID와 채널 거래, 원판매 장소, 최초 접수와 검수 수량을 반환한다. */
public record IntegratedReturn(String returnId, String externalReturnId, String externalTransactionId,
                               String sourceSystem, String locationId, String status, Instant requestedAt,
                               Instant inspectedAt, List<Line> items) {
    // 멱등 응답 보관 기간 뒤에도 저장된 최초 접수 내용을 검증한다.
    public ReturnRequest original() {
        var lines = items.stream().map(line -> new ReturnRequest.Item(
                line.externalItemId().toUpperCase(Locale.ROOT), line.requestedQuantity())).toList();
        return new ReturnRequest(externalReturnId, externalTransactionId, requestedAt, ReturnRequest.sorted(lines));
    }

    public record Line(String externalItemId, int requestedQuantity, int normalQuantity, int defectiveQuantity) {
    }
}
