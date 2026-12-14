package com.soloerp.erp.sales.dto;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;

import tools.jackson.databind.JsonNode;

/** 채널에서 결제한 거래와 예약 참조, 품목별 가격 스냅샷을 전달한다. */
public record SaleConfirm(String externalTransactionId, String reservationId, String locationId,
                          String paymentId, Instant paidAt, List<SaleLine> items) {
    private static final Set<String> FIELDS = Set.of("externalTransactionId", "reservationId", "locationId",
            "paymentId", "paidAt", "items");
    private static final Set<String> ITEM_FIELDS = Set.of("externalItemId", "skuId", "productName", "quantity",
            "unitPrice", "discountAmount", "paidAmount");
    private static final Pattern WON = Pattern.compile("0|[1-9][0-9]{0,14}");

    public static SaleConfirm from(JsonNode json) {
        requireFields(json, FIELDS);
        var items = json.get("items");
        if (!items.isArray() || items.isEmpty() || items.size() > 100) {
            throw invalid("품목은 1개 이상 100개 이하로 입력해 주세요.");
        }
        var result = new ArrayList<SaleLine>();
        var ids = new HashSet<String>();
        for (var item : items) {
            requireFields(item, ITEM_FIELDS);
            String id = code(item, "externalItemId");
            if (!ids.add(id.toUpperCase(Locale.ROOT))) {
                throw invalid("같은 채널 품목 ID를 중복해서 입력할 수 없습니다.");
            }
            var quantity = item.get("quantity");
            if (!quantity.isIntegralNumber() || !quantity.canConvertToInt() || quantity.asInt() < 1) {
                throw invalid("판매 수량을 1 이상의 정수로 입력해 주세요.");
            }
            result.add(new SaleLine(id, code(item, "skuId").toUpperCase(Locale.ROOT),
                    text(item, "productName", 160), quantity.asInt(), won(item, "unitPrice"),
                    won(item, "discountAmount"), won(item, "paidAmount")));
        }
        // 품목 배열의 입력 순서가 달라도 같은 거래 스냅샷으로 판정한다.
        result.sort(Comparator.comparing(SaleLine::externalItemId));
        return new SaleConfirm(code(json, "externalTransactionId"), code(json, "reservationId"),
                code(json, "locationId"), code(json, "paymentId"), date(json), List.copyOf(result));
    }

    private static String code(JsonNode json, String field) {
        return CatalogInput.code(text(json, field, 64), field);
    }

    private static String text(JsonNode json, String field, int max) {
        var value = json.get(field);
        if (!value.isString() || value.stringValue().isBlank()
                || value.stringValue().codePointCount(0, value.stringValue().length()) > max) {
            throw invalid(field + " 필드의 값을 확인해 주세요.");
        }
        return value.stringValue();
    }

    private static String won(JsonNode json, String field) {
        var amount = text(json, field, 15);
        if (!WON.matcher(amount).matches()) {
            throw invalid(field + " 필드는 원화 정수 문자열이어야 합니다.");
        }
        return amount;
    }

    private static Instant date(JsonNode json) {
        try {
            var instant = OffsetDateTime.parse(text(json, "paidAt", 64)).toInstant().truncatedTo(ChronoUnit.MICROS);
            if (instant.isBefore(Instant.parse("1000-01-01T00:00:00Z"))
                    || !instant.isBefore(Instant.parse("+10000-01-01T00:00:00Z"))) {
                throw invalid("paidAt 필드의 날짜 범위를 확인해 주세요.");
            }
            return instant;
        } catch (DateTimeParseException failure) {
            throw invalid("paidAt 필드에 시간대가 포함된 날짜와 시각을 입력해 주세요.");
        }
    }

    private static void requireFields(JsonNode json, Set<String> expected) {
        if (json == null || !json.isObject() || !expected.equals(new HashSet<>(json.propertyNames()))) {
            throw invalid("요청 필드를 확인해 주세요.");
        }
    }

    private static ApiProblem invalid(String message) {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message);
    }
}
