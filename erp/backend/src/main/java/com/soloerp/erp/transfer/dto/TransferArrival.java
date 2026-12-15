package com.soloerp.erp.transfer.dto;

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

/** 도착 담당자가 제출하는 업무 요청 식별자와 SKU별 실측 수량이다. */
public record TransferArrival(String arrivalRequestId, List<Item> items) {
    public record Item(String skuId, int observedQuantity) {
    }

    public static TransferArrival from(JsonNode body) {
        requireFields(body, Set.of("arrivalRequestId", "items"));
        var key = body.get("arrivalRequestId");
        var values = body.get("items");
        if (!key.isString() || !values.isArray() || values.isEmpty() || values.size() > 100) {
            throw invalid();
        }
        var items = new ArrayList<Item>();
        var seen = new HashSet<String>();
        for (var row : values) {
            requireFields(row, Set.of("skuId", "observedQuantity"));
            var sku = row.get("skuId");
            var observed = row.get("observedQuantity");
            if (!sku.isString() || !observed.isIntegralNumber() || !observed.canConvertToInt() || observed.asInt() < 0) {
                throw invalid();
            }
            String code = CatalogInput.code(sku.stringValue(), "skuId").toUpperCase(Locale.ROOT);
            if (!seen.add(code)) {
                throw invalid();
            }
            items.add(new Item(code, observed.asInt()));
        }
        items.sort(Comparator.comparing(Item::skuId));
        return new TransferArrival(CatalogInput.code(key.stringValue(), "arrivalRequestId"), List.copyOf(items));
    }

    private static void requireFields(JsonNode node, Set<String> fields) {
        if (node == null || !node.isObject() || !fields.equals(new HashSet<>(node.propertyNames()))) {
            throw invalid();
        }
    }

    private static ApiProblem invalid() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "도착 SKU와 실측 수량을 확인해 주세요.");
    }
}
