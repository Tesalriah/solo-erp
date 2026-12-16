package com.soloerp.erp.returns.dto;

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

/** 반품 품목별 정상·불량 인정 수량을 확정한다. 요청에 없는 품목의 인정 수량은 0이다. */
public record Inspection(List<Line> items, String note) {
    public static Inspection from(JsonNode body) {
        if (body == null || !body.isObject() || body.propertyNames().stream()
                .anyMatch(field -> !Set.of("items", "note").contains(field))) {
            throw invalid();
        }
        var input = body.path("items");
        if (!input.isArray() || input.isEmpty() || input.size() > 100) {
            throw invalid();
        }
        String note = null;
        if (body.has("note")) {
            if (!body.path("note").isString()) {
                throw invalid();
            }
            note = body.path("note").asString();
            if (note.isEmpty() || note.codePointCount(0, note.length()) > 512) {
                throw invalid();
            }
        }
        var lines = new ArrayList<Line>();
        var seen = new HashSet<String>();
        for (var row : input) {
            if (!row.isObject() || !Set.of("externalItemId", "normalQuantity", "defectiveQuantity")
                    .equals(new HashSet<>(row.propertyNames())) || !row.path("externalItemId").isString()) {
                throw invalid();
            }
            String item = CatalogInput.code(row.path("externalItemId").asString(), "externalItemId").toUpperCase(Locale.ROOT);
            if (!seen.add(item)) {
                throw invalid();
            }
            lines.add(new Line(item, quantity(row.path("normalQuantity")), quantity(row.path("defectiveQuantity"))));
        }
        lines.sort(Comparator.comparing(Line::externalItemId));
        return new Inspection(List.copyOf(lines), note);
    }

    private static int quantity(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < 0) {
            throw invalid();
        }
        return value.asInt();
    }

    private static ApiProblem invalid() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "검수 품목과 정상·불량 수량을 확인해 주세요.");
    }

    public record Line(String externalItemId, int normalQuantity, int defectiveQuantity) {
    }
}
