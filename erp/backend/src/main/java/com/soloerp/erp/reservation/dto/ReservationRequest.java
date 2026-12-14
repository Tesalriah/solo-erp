package com.soloerp.erp.reservation.dto;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;

import tools.jackson.databind.JsonNode;

/** 재고를 확보할 거래와 장소, SKU별 수량을 받는다. */
public record ReservationRequest(String reservationRequestId, String externalTransactionId, String locationId,
                                 List<Item> items) {
    public record Item(String skuId, int quantity) {
    }

    public static ReservationRequest from(JsonNode json) {
        requiredFields(json, Set.of("reservationRequestId", "externalTransactionId", "locationId", "items"));
        var items = json.get("items");
        if (!items.isArray() || items.isEmpty() || items.size() > 100) {
            throw invalid("품목은 1개 이상 100개 이하로 입력해 주세요.");
        }

        var result = new ArrayList<Item>();
        var codes = new HashSet<String>();
        for (var item : items) {
            requiredFields(item, Set.of("skuId", "quantity"));
            String skuId = code(item, "skuId").toUpperCase(Locale.ROOT);
            var quantity = item.get("quantity");
            if (!quantity.isIntegralNumber() || !quantity.canConvertToInt() || quantity.asInt() < 1) {
                throw invalid("품목 수량은 1 이상의 정수로 입력해 주세요.");
            }
            if (!codes.add(skuId)) {
                throw invalid("같은 SKU를 중복해서 입력할 수 없습니다.");
            }
            result.add(new Item(skuId, quantity.asInt()));
        }
        // 배열 순서가 달라도 같은 품목·수량이면 같은 요청으로 판정한다.
        result.sort(Comparator.comparing(Item::skuId));
        return new ReservationRequest(code(json, "reservationRequestId"), code(json, "externalTransactionId"),
                code(json, "locationId"), List.copyOf(result));
    }

    private static String code(JsonNode json, String field) {
        var value = json.get(field);
        if (!value.isString()) {
            throw invalid(field + " 필드의 값을 확인해 주세요.");
        }
        return CatalogInput.code(value.stringValue(), field);
    }

    private static void requiredFields(JsonNode json, Set<String> expected) {
        if (json == null || !json.isObject() || !expected.equals(new HashSet<>(json.propertyNames()))) {
            throw invalid("요청 필드를 확인해 주세요.");
        }
    }

    private static ApiProblem invalid(String message) {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message);
    }
}
