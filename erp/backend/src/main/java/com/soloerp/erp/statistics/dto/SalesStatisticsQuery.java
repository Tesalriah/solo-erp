package com.soloerp.erp.statistics.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Set;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.web.ApiProblem;
import org.springframework.http.HttpStatus;

/** 요청한 서울 영업일과 선택한 판매 통계 분류·필터다. */
public record SalesStatisticsQuery(LocalDate from, LocalDate to, String source, String location, String sku,
                                   Long category, Bucket bucket) {
    public static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    public static SalesStatisticsQuery from(String from, String to, String source, String location, String sku,
                                             String category, String bucket) {
        LocalDate first = date(from);
        LocalDate last = date(to);
        if (last.isBefore(first) || (source != null && !Set.of("POS", "SHOP").contains(source))) {
            throw invalid();
        }
        try {
            return new SalesStatisticsQuery(first, last, source, CatalogInput.code(location, "locationId"),
                    CatalogInput.code(sku, "skuId"), category == null ? null : CatalogInput.id(category, "categoryId"),
                    bucket == null ? Bucket.DATE : Bucket.valueOf(bucket));
        } catch (IllegalArgumentException invalid) {
            throw invalid();
        }
    }

    // DB의 UTC 컬럼은 시작 이상, 마지막 서울 영업일 다음 날 시작 미만으로 비교한다.
    public LocalDateTime startUtc() {
        return utcStart(from);
    }

    public LocalDateTime endUtc() {
        return utcStart(to.plusDays(1));
    }

    private static LocalDateTime utcStart(LocalDate day) {
        return LocalDateTime.ofInstant(day.atStartOfDay(SEOUL).toInstant(), ZoneOffset.UTC);
    }

    private static LocalDate date(String value) {
        if (value == null || !value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw invalid();
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException invalid) {
            throw invalid();
        }
    }

    private static ApiProblem invalid() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "조회 기간 또는 매출 분류를 확인해 주세요.");
    }

    public enum Bucket {
        DATE, CHANNEL, LOCATION, SKU, CATEGORY
    }
}
