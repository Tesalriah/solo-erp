package com.soloerp.erp.inventory.dto;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;

/** 담당 장소의 이력 조회 조건을 MySQL의 UTC 저장 정밀도로 맞춘다. */
public record StockHistoryQuery(String locationId, String skuId, String referenceId,
                                LocalDateTime from, LocalDateTime to, Search page) {
    public static StockHistoryQuery from(String location, String sku, String reference, String from, String to,
                                         String page, String size) {
        var start = utc(from);
        var end = utc(to);
        if (start != null && end != null && start.isAfter(end)) {
            throw invalid("조회 시작 시각은 종료 시각보다 늦을 수 없습니다.");
        }
        var lower = start == null ? null : start.truncatedTo(ChronoUnit.MICROS);
        // 시작과 종료는 모두 포함한다. 저장 정밀도보다 자세한 시작 시각은 다음 마이크로초부터 조회한다.
        if (lower != null && lower.isBefore(start)) {
            lower = lower.plus(1, ChronoUnit.MICROS);
        }
        return new StockHistoryQuery(CatalogInput.code(location, "locationId"), CatalogInput.code(sku, "skuId"),
                CatalogInput.code(reference, "referenceId"), lower, end == null ? null : end.truncatedTo(ChronoUnit.MICROS),
                Search.from(null, page, size));
    }

    private static LocalDateTime utc(String value) {
        if (value == null) {
            return null;
        }
        try {
            var date = OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
            if (date.getYear() < 1000 || date.isAfter(LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999999000))) {
                throw invalid("조회 시각의 연도 범위를 확인해 주세요.");
            }
            return date;
        } catch (DateTimeParseException error) {
            throw invalid("조회 시각은 시간대를 포함해야 합니다.");
        }
    }

    private static ApiProblem invalid(String message) {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message);
    }
}
