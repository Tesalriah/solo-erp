package com.soloerp.pos.sales.dto;

import java.time.Instant;
import java.util.List;

/** ERP 확정 시각과 판매 당시의 품목 스냅샷을 제공하는 영수증이다. */
public record PosReceipt(String receiptNumber, String saleId, String storeId, Instant completedAt,
                         String paidAmount, List<PosSale.Line> items) {
}
