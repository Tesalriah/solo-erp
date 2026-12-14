package com.soloerp.erp.purchase.dto;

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

/** 발주 초안의 업무 요청 ID, 거래처 ID와 SKU별 수량·원화 매입단가를 받는다. */
public record PurchaseCreate(String purchaseRequestId, String supplierId, List<Item> items) {
    private static final Set<String> FIELDS = Set.of("purchaseRequestId", "supplierId", "items");
    private static final Set<String> ITEM_FIELDS = Set.of("skuId", "quantity", "unitCost");
    private static final Pattern WON = Pattern.compile("0|[1-9][0-9]{0,14}");

    public record Item(String skuId, int quantity, String unitCost) {
        public static final Comparator<Item> ORDER = Comparator.comparing(Item::skuId)
                .thenComparingInt(Item::quantity).thenComparing(Item::unitCost);
    }

    public static PurchaseCreate from(JsonNode json) {
        requireFields(json, FIELDS);
        String request = CatalogInput.code(text(json, "purchaseRequestId"), "purchaseRequestId");
        return new PurchaseCreate(request, supplier(json), parseItems(json.get("items")));
    }

    static String supplier(JsonNode json) {
        return Long.toString(CatalogInput.id(text(json, "supplierId"), "supplierId"));
    }

    static List<Item> parseItems(JsonNode items) {
        if (!items.isArray() || items.isEmpty() || items.size() > 100) {
            throw invalid("발주 품목은 1개 이상 100개 이하로 입력해 주세요.");
        }
        var parsed = new ArrayList<Item>();
        for (var item : items) {
            requireFields(item, ITEM_FIELDS);
            var quantity = item.get("quantity");
            if (!quantity.isIntegralNumber() || !quantity.canConvertToInt() || quantity.asInt() < 1) {
                throw invalid("발주 수량을 1 이상의 정수로 입력해 주세요.");
            }
            var cost = text(item, "unitCost");
            if (!WON.matcher(cost).matches()) {
                throw invalid("매입단가는 원화 정수 문자열로 입력해 주세요.");
            }
            var sku = CatalogInput.code(text(item, "skuId"), "skuId");
            parsed.add(new Item(sku.toUpperCase(Locale.ROOT), quantity.asInt(), cost));
        }

        // 같은 발주 품목을 다른 순서로 전달해도 동일 요청으로 비교한다.
        parsed.sort(Item.ORDER);
        return List.copyOf(parsed);
    }

    private static String text(JsonNode json, String field) {
        var node = json.get(field);
        if (!node.isString()) {
            throw invalid(field + " 필드의 값을 확인해 주세요.");
        }
        return node.stringValue();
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
