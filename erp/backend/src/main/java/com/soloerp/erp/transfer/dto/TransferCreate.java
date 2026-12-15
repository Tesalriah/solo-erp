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

/** 출발·도착 장소와 요청할 SKU별 수량을 받는다. */
public record TransferCreate(String transferRequestId, String sourceLocationId, String destinationLocationId,
                             List<Item> items) {
    private static final Set<String> FIELDS = Set.of("transferRequestId", "sourceLocationId", "destinationLocationId", "items");
    private static final Set<String> ITEM_FIELDS = Set.of("skuId", "quantity");

    public record Item(String skuId, int quantity) {
    }

    public static TransferCreate from(JsonNode body) {
        validate(body, FIELDS);
        String source = code(body, "sourceLocationId").toUpperCase(Locale.ROOT);
        String destination = code(body, "destinationLocationId").toUpperCase(Locale.ROOT);
        if (source.equals(destination)) {
            throw invalid();
        }
        return new TransferCreate(code(body, "transferRequestId"), source, destination, parseItems(body.get("items")));
    }

    static List<Item> parseItems(JsonNode values) {
        if (!values.isArray() || values.isEmpty() || values.size() > 100) {
            throw invalid();
        }
        var items = new ArrayList<Item>();
        var seen = new HashSet<String>();
        for (var row : values) {
            validate(row, ITEM_FIELDS);
            String sku = code(row, "skuId").toUpperCase(Locale.ROOT);
            var count = row.get("quantity");
            if (!seen.add(sku) || !count.isIntegralNumber() || !count.canConvertToInt() || count.asInt() < 1) {
                throw invalid();
            }
            items.add(new Item(sku, count.asInt()));
        }
        // 재전송 순서에 관계없이 SKU별 내용이 같으면 동일한 요청이다.
        items.sort(Comparator.comparing(Item::skuId));
        return List.copyOf(items);
    }

    private static String code(JsonNode node, String field) {
        if (!node.get(field).isString()) {
            throw invalid();
        }
        return CatalogInput.code(node.get(field).stringValue(), field);
    }

    private static void validate(JsonNode node, Set<String> expected) {
        if (node == null || !node.isObject() || !expected.equals(new HashSet<>(node.propertyNames()))) {
            throw invalid();
        }
    }

    private static ApiProblem invalid() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "이동 장소와 품목 수량을 확인해 주세요.");
    }
}
