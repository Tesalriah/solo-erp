package com.soloerp.shop.returns.dto;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.soloerp.shop.web.ShopApiProblem;
import tools.jackson.databind.JsonNode;

/** Shop 회원에게 공개할 반품 상태와 원주문 기준 검수 수량·환불 금액이다. */
public record ShopReturn(String returnId, String clientReturnId, String status, Instant requestedAt,
                         List<Line> items, String refundStatus, String refundedAmount, String refundIntegrationStatus) {
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    /** 최초 접수 본문에는 고객 반품 식별자와 원주문 품목별 수량을 받는다. */
    public record Request(String clientReturnId, List<Item> items) {
        public static Request from(JsonNode body) {
            requireFields(body, Set.of("clientReturnId", "items"));
            var items = body.path("items");
            if (!items.isArray() || items.isEmpty() || items.size() > 100 || !body.path("clientReturnId").isString()) {
                throw ShopApiProblem.INVALID_RETURN_INPUT.exception();
            }
            var parsed = new ArrayList<Item>();
            var seen = new HashSet<String>();
            for (var row : items) {
                requireFields(row, Set.of("externalItemId", "quantity"));
                var quantity = row.path("quantity");
                if (!row.path("externalItemId").isString() || !quantity.isIntegralNumber()
                        || !quantity.canConvertToInt() || quantity.asInt() < 1) {
                    throw ShopApiProblem.INVALID_RETURN_INPUT.exception();
                }
                var item = code(row.path("externalItemId").asString()).toUpperCase(Locale.ROOT);
                if (!seen.add(item)) {
                    throw ShopApiProblem.INVALID_RETURN_INPUT.exception();
                }
                parsed.add(new Item(item, quantity.asInt()));
            }
            return new Request(code(body.path("clientReturnId").asString()), sorted(parsed));
        }

        private static void requireFields(JsonNode value, Set<String> fields) {
            if (value == null || !value.isObject() || !fields.equals(new HashSet<>(value.propertyNames()))) {
                throw ShopApiProblem.INVALID_RETURN_INPUT.exception();
            }
        }
    }

    public static String code(String value) {
        if (value == null || !IDENTIFIER.matcher(value).matches()) {
            throw ShopApiProblem.INVALID_RETURN_INPUT.exception();
        }
        return value;
    }

    public static List<Item> sorted(List<Item> items) {
        return items.stream().sorted(Comparator.comparing(Item::externalItemId)).toList();
    }

    public record Item(String externalItemId, int quantity) {
    }

    /** 정상·불량 수량은 ERP 검수 결과이며 합계는 최초 요청 수량을 초과할 수 없다. */
    public record Line(String externalItemId, int requestedQuantity, int normalQuantity, int defectiveQuantity) {
        public Item requested() {
            return new Item(externalItemId.toUpperCase(Locale.ROOT), requestedQuantity);
        }
    }

    public record Page(List<ShopReturn> items, int page, int size, boolean hasNext) {
    }
}
