package com.soloerp.erp.stockcount.dto;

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

/** 담당 장소와 SKU별 정상 실사 수량, 실사 사유를 받는다. */
public record CountCreate(String countRequestId, String locationId, String reason, List<Item> items) {
    public record Item(String skuId, int countedQuantity) {
    }

    public static CountCreate from(JsonNode body) {
        requireFields(body, Set.of("countRequestId", "locationId", "reason", "items"));
        var values = body.get("items");
        String reason = text(body, "reason");
        if (!values.isArray() || values.isEmpty() || values.size() > 100 || reason.isBlank()
                || reason.codePointCount(0, reason.length()) > 512) {
            throw invalid();
        }
        var items = new ArrayList<Item>();
        var seen = new HashSet<String>();
        for (var line : values) {
            requireFields(line, Set.of("skuId", "countedQuantity"));
            var quantity = line.get("countedQuantity");
            String sku = CatalogInput.code(text(line, "skuId"), "skuId").toUpperCase(Locale.ROOT);
            if (!seen.add(sku) || !quantity.isIntegralNumber() || !quantity.canConvertToInt() || quantity.asInt() < 0) {
                throw invalid();
            }
            items.add(new Item(sku, quantity.asInt()));
        }
        items.sort(Comparator.comparing(Item::skuId));
        return new CountCreate(CatalogInput.code(text(body, "countRequestId"), "countRequestId"),
                CatalogInput.code(text(body, "locationId"), "locationId"), reason.strip(), List.copyOf(items));
    }

    private static void requireFields(JsonNode value, Set<String> expected) {
        if (value == null || !value.isObject() || !expected.equals(new HashSet<>(value.propertyNames()))) {
            throw invalid();
        }
    }

    private static String text(JsonNode value, String field) {
        if (!value.get(field).isString()) {
            throw invalid();
        }
        return value.get(field).stringValue();
    }

    private static ApiProblem invalid() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "실사 장소와 정상 수량, 사유를 확인해 주세요.");
    }
}
