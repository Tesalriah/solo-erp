package com.soloerp.erp.statistics.dto;

import java.time.LocalDate;
import java.util.List;

/** 서울 영업일별 판매 수량과 원 단위 금액을 응답한다. */
public record SalesStatistics(LocalDate from, LocalDate to, String timeZone, List<Bucket> items) {
    /** 선택하지 않은 분류는 null이다. 환불만 발생한 날의 순매출은 음수일 수 있다. */
    public record Bucket(LocalDate date, String sourceSystem, String locationId, String skuId, String categoryId,
                         long soldQuantity, String grossAmount, String discountAmount, String refundAmount,
                         String netAmount) {
    }
}
