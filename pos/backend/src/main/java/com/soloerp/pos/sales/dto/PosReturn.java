package com.soloerp.pos.sales.dto;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.soloerp.pos.web.PosApiProblem;
import tools.jackson.databind.JsonNode;

/** 세션 매장의 반품 접수와 ERP에서 확인한 검수·환불 결과를 반환한다. */
public record PosReturn(String returnId, String clientReturnId, String status, Instant requestedAt, List<Line> items,
                        String refundStatus, String refundedAmount, String refundIntegrationStatus) {
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    public static String reference(String value) {
        if (value != null && !CODE.matcher(value).matches()) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
        return value;
    }

    public record Line(String externalItemId, int requestedQuantity, int normalQuantity, int defectiveQuantity) {
    }

    public record Item(String externalItemId, int quantity) {
    }

    public record Page(List<PosReturn> items, int page, int size, boolean hasNext) {
    }

    /** 반품 식별자와 원판매의 품목 ID·수량만 받는다. 접수 시각은 POS가 기록한다. */
    public record Request(String clientReturnId, List<Item> items) {
        public static Request from(JsonNode body) {
            fields(body, Set.of("clientReturnId", "items"));
            var input = body.path("items");
            if (!body.path("clientReturnId").isString() || !input.isArray() || input.isEmpty() || input.size() > 100) {
                throw PosApiProblem.INVALID_REQUEST.exception();
            }
            var rows = new ArrayList<Item>();
            var seen = new HashSet<String>();
            for (var line : input) {
                fields(line, Set.of("externalItemId", "quantity"));
                if (!line.path("externalItemId").isString()) {
                    throw PosApiProblem.INVALID_REQUEST.exception();
                }
                var id = reference(line.path("externalItemId").asString()).toUpperCase(Locale.ROOT);
                var quantity = line.path("quantity");
                if (!seen.add(id) || !quantity.isIntegralNumber() || !quantity.canConvertToInt() || quantity.asInt() < 1) {
                    throw PosApiProblem.INVALID_REQUEST.exception();
                }
                rows.add(new Item(id, quantity.asInt()));
            }
            rows.sort(Comparator.comparing(Item::externalItemId));
            return new Request(reference(body.path("clientReturnId").asString()), List.copyOf(rows));
        }

        private static void fields(JsonNode body, Set<String> required) {
            if (body == null || !body.isObject() || !required.equals(new HashSet<>(body.propertyNames()))) {
                throw PosApiProblem.INVALID_REQUEST.exception();
            }
        }
    }
}
