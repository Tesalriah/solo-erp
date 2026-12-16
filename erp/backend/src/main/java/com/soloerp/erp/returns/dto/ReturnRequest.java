package com.soloerp.erp.returns.dto;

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

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.web.ApiProblem;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

/** 채널 서버에서 최초 접수한 반품 시각과 원판매 품목별 수량이다. */
public record ReturnRequest(String externalReturnId, String externalTransactionId, Instant requestedAt,
                            List<Item> items) {
    public static ReturnRequest from(JsonNode body) {
        fields(body, Set.of("externalReturnId", "externalTransactionId", "requestedAt", "items"));
        var rows = body.path("items");
        if (!rows.isArray() || rows.isEmpty() || rows.size() > 100 || !body.path("requestedAt").isString()) {
            throw invalid();
        }
        var result = new ArrayList<Item>();
        var seen = new HashSet<String>();
        for (var row : rows) {
            fields(row, Set.of("externalItemId", "quantity"));
            var id = code(row, "externalItemId").toUpperCase(Locale.ROOT);
            var quantity = row.path("quantity");
            if (!quantity.isIntegralNumber() || !quantity.canConvertToInt() || quantity.asInt() < 1 || !seen.add(id)) {
                throw invalid();
            }
            result.add(new Item(id, quantity.asInt()));
        }
        return new ReturnRequest(code(body, "externalReturnId"), code(body, "externalTransactionId"),
                time(body.path("requestedAt").asString()), sorted(result));
    }

    public static List<Item> sorted(List<Item> items) {
        return items.stream().sorted(Comparator.comparing(Item::externalItemId)).toList();
    }

    private static Instant time(String input) {
        try {
            return OffsetDateTime.parse(input).toInstant().truncatedTo(ChronoUnit.MICROS);
        } catch (DateTimeParseException invalid) {
            throw invalid();
        }
    }

    private static String code(JsonNode body, String field) {
        if (!body.path(field).isString()) {
            throw invalid();
        }
        return CatalogInput.code(body.path(field).asString(), field);
    }

    private static void fields(JsonNode body, Set<String> expected) {
        if (body == null || !body.isObject() || !expected.equals(new HashSet<>(body.propertyNames()))) {
            throw invalid();
        }
    }

    private static ApiProblem invalid() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "반품 식별자, 접수 시각과 품목 수량을 확인해 주세요.");
    }

    public record Item(String externalItemId, int quantity) {
    }
}
