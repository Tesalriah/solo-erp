package com.soloerp.erp.transfer.dto;

import java.util.List;

/** 장소 간 이동의 상태와 SKU별 발주·이동·도착 수량이다. */
public record StockTransfer(String transferId, String sourceLocationId, String destinationLocationId,
                            String status, String requestedBy, String approvedBy, List<Line> items) {
    public record Line(String skuId, int requestedQuantity, int shippedQuantity, int receivedQuantity,
                       int approvedLossQuantity, int inTransitQuantity) {
    }
}
