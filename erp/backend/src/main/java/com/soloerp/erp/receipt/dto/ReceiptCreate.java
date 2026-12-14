package com.soloerp.erp.receipt.dto;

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

/** 발주의 어느 품목을 담당 장소에 입고했는지 지정한다. */
public record ReceiptCreate(String receiptRequestId, String purchaseOrderId, String locationId, List<Receipt.Line> items) {
    private static final Set<String> FIELDS = Set.of("receiptRequestId", "purchaseOrderId", "locationId", "items");
    private static final Set<String> LINE_FIELDS = Set.of("purchaseItemId", "quantity");

    public static ReceiptCreate from(JsonNode json) {
        checkFields(json, FIELDS);
        var items = json.get("items");
        if (!items.isArray() || items.isEmpty() || items.size() > 100) {
            throw invalid("입고 품목은 1개 이상 100개 이하로 입력해 주세요.");
        }
        var lines = new ArrayList<Receipt.Line>();
        var seen = new HashSet<Long>();
        for (var item : items) {
            checkFields(item, LINE_FIELDS);
            long id = CatalogInput.id(text(item, "purchaseItemId"), "purchaseItemId");
            var quantity = item.get("quantity");
            if (!seen.add(id) || !quantity.isIntegralNumber() || !quantity.canConvertToInt() || quantity.asInt() < 1) {
                throw invalid("서로 다른 발주 품목에 1 이상의 입고 수량을 입력해 주세요.");
            }
            lines.add(new Receipt.Line(Long.toString(id), quantity.asInt()));
        }
        // 배열의 순서와 발주 번호 대소문자는 같은 업무 요청의 판단에 영향을 주지 않는다.
        lines.sort(Comparator.comparing(Receipt.Line::purchaseItemId));
        return new ReceiptCreate(CatalogInput.code(text(json, "receiptRequestId"), "receiptRequestId"),
                CatalogInput.code(text(json, "purchaseOrderId"), "purchaseOrderId").toUpperCase(Locale.ROOT),
                CatalogInput.code(text(json, "locationId"), "locationId"), List.copyOf(lines));
    }

    private static String text(JsonNode json, String field) {
        var node = json.get(field);
        if (!node.isString()) {
            throw invalid(field + " 필드의 값을 확인해 주세요.");
        }
        return node.stringValue();
    }

    private static void checkFields(JsonNode json, Set<String> expected) {
        if (json == null || !json.isObject() || !expected.equals(new HashSet<>(json.propertyNames()))) {
            throw invalid("입고 요청 필드를 확인해 주세요.");
        }
    }

    private static ApiProblem invalid(String message) {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message);
    }
}
