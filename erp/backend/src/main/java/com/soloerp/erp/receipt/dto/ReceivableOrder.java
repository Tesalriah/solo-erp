package com.soloerp.erp.receipt.dto;

import java.util.List;

/** 입고 담당자가 확인하는 발주 품목과 수량이다. 구매 가격과 직원 정보는 포함하지 않는다. */
public record ReceivableOrder(String purchaseOrderId, String status, List<Item> items) {
    public record Item(String purchaseItemId, String skuId, int orderedQuantity, int receivedQuantity,
                       int cancelledQuantity, int remainingQuantity) {
    }
}
