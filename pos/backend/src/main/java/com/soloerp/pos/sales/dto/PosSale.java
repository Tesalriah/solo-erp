package com.soloerp.pos.sales.dto;

import java.time.Instant;
import java.util.List;

/** 매장의 판매 상태와 거래 시점에 저장한 품목 정보를 반환한다. */
public record PosSale(String saleId, String clientSaleId, String storeId, String status, String integrationStatus,
                      Instant completedAt, List<Line> items) {
    /** 판매 품목의 금액은 원 단위 문자열이며 현재 상품 가격을 다시 조회하지 않는다. */
    public record Line(String externalItemId, String skuId, String productName, int quantity, String unitPrice,
                       String discountAmount, String paidAmount) {
    }

    public record Page(List<PosSale> items, int page, int size, boolean hasNext) {
    }

    /** 판매 수명 주기와 별개로 ERP 전송 결과를 나타낸다. */
    public enum IntegrationStatus {
        PENDING, SUCCEEDED, RETRY_PENDING, REQUIRES_REVIEW
    }

    public enum Status {
        PENDING_PAYMENT, PENDING_ERP, COMPLETED, CANCEL_PENDING, CANCELLED
    }
}
