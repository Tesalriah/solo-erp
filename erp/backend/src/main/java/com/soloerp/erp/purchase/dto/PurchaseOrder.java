package com.soloerp.erp.purchase.dto;

import java.time.Instant;
import java.util.List;

/** 발주서 상태와 요청·승인 직원 식별자, 품목별 수량 및 미입고 잔량이다. */
public record PurchaseOrder(String purchaseOrderId, String supplierId, String status, String requestedBy,
                            String approvedBy, Instant createdAt, List<Item> items) {
    public record Item(String purchaseItemId, String skuId, int orderedQuantity, int receivedQuantity,
                       int cancelledQuantity, int remainingQuantity, String unitCost) {
    }
}
