package com.soloerp.pos.sales.dto;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.soloerp.pos.web.PosApiProblem;
import tools.jackson.databind.JsonNode;

/** 매장 단말, 채널 거래 키, SKU별 수량을 받는다. 가격은 서버가 ERP에서 조회한다. */
public record PosSaleCreate(String clientSaleId, String terminalId, List<Item> items) {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    public static PosSaleCreate from(JsonNode body) {
        fields(body, Set.of("clientSaleId", "terminalId", "items"));
        var requested = body.path("items");
        if (!requested.isArray() || requested.isEmpty() || requested.size() > 100) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
        var lines = new ArrayList<Item>();
        var seen = new HashSet<String>();
        for (var item : requested) {
            fields(item, Set.of("skuId", "quantity"));
            String sku = id(item.path("skuId")).toUpperCase(Locale.ROOT);
            var quantity = item.path("quantity");
            if (!quantity.isIntegralNumber() || !quantity.canConvertToInt() || quantity.asInt() < 1 || !seen.add(sku)) {
                throw PosApiProblem.INVALID_REQUEST.exception();
            }
            lines.add(new Item(sku, quantity.asInt()));
        }
        // 품목 입력 순서가 달라도 같은 SKU와 수량이면 같은 예약으로 처리한다.
        lines.sort(Comparator.comparing(Item::skuId));
        return new PosSaleCreate(id(body.path("clientSaleId")), id(body.path("terminalId")).toUpperCase(Locale.ROOT),
                List.copyOf(lines));
    }

    public static String key(String value) {
        if (value == null || value.isBlank() || value.codePointCount(0, value.length()) > 64) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
        return value;
    }

    private static String id(JsonNode field) {
        if (!field.isString() || !ID.matcher(field.asString()).matches()) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
        return field.asString();
    }

    private static void fields(JsonNode value, Set<String> expected) {
        if (value == null || !value.isObject() || !expected.equals(new HashSet<>(value.propertyNames()))) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
    }

    /** 정규화된 ERP SKU와 1 이상의 판매 수량이다. */
    public record Item(String skuId, int quantity) {
    }
}
