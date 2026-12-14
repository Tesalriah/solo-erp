package com.soloerp.erp.receipt.dto;

import java.time.Instant;
import java.util.List;

/** 확정 입고의 발주·장소·품목과 입고 시각을 반환한다. */
public record Receipt(String receiptId, String purchaseOrderId, String locationId, Instant confirmedAt, List<Line> items) {
    public record Line(String purchaseItemId, int quantity) {
    }
}
