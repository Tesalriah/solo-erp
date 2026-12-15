package com.soloerp.erp.stockcount.dto;

import java.time.Instant;
import java.util.List;

/** 등록된 실사의 정상 수량과 등록 당시 장부·예약 수량을 제공한다. */
public record StockCount(String stockCountId, String locationId, String status, String requestedBy,
                         String approvedBy, Instant recordedAt, List<Line> items) {
    public record Line(String skuId, int countedQuantity, int bookQuantity, int reservedAtCount, boolean hold) {
    }
}
