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

/** 채널이 완료한 환불의 식별자, 시각과 원 단위 품목 금액을 받는다. */
public record RefundConfirmation(String externalRefundId, Instant completedAt, List<Line> items) {
    public static RefundConfirmation from(JsonNode body) {
        requireFields(body, Set.of("externalRefundId", "completedAt", "items"));
        var input = body.path("items");
        if (!input.isArray() || input.isEmpty() || input.size() > 100) {
            throw invalid();
        }
        var lines = new ArrayList<Line>();
        var seen = new HashSet<String>();
        for (var item : input) {
            requireFields(item, Set.of("externalItemId", "amount"));
            var id = CatalogInput.code(text(item, "externalItemId"), "externalItemId").toUpperCase(Locale.ROOT);
            var amount = text(item, "amount");
            if (!amount.matches("0|[1-9][0-9]{0,14}") || !seen.add(id)) {
                throw invalid();
            }
            lines.add(new Line(id, amount));
        }
        try {
            return new RefundConfirmation(CatalogInput.code(text(body, "externalRefundId"), "externalRefundId"),
                    OffsetDateTime.parse(text(body, "completedAt")).toInstant().truncatedTo(ChronoUnit.MICROS), sorted(lines));
        } catch (DateTimeParseException invalid) {
            throw invalid();
        }
    }

    public static List<Line> sorted(List<Line> items) {
        return items.stream().sorted(Comparator.comparing(Line::externalItemId)).toList();
    }

    private static void requireFields(JsonNode value, Set<String> fields) {
        if (value == null || !value.isObject() || !fields.equals(new HashSet<>(value.propertyNames()))) {
            throw invalid();
        }
    }

    private static String text(JsonNode value, String field) {
        if (!value.path(field).isString()) {
            throw invalid();
        }
        return value.path(field).asString();
    }

    private static ApiProblem invalid() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "환불 식별자, 완료 시각과 품목 금액을 확인해 주세요.");
    }

    public record Line(String externalItemId, String amount) {
    }
}
