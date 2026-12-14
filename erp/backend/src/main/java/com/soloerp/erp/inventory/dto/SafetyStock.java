package com.soloerp.erp.inventory.dto;

import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;

import tools.jackson.databind.JsonNode;

/** 안전재고 기준값은 0 이상의 32비트 정수다. */
public record SafetyStock(int safetyStockQuantity) {
    public static SafetyStock from(JsonNode body) {
        if (body == null || !body.isObject() || body.size() != 1) {
            throw invalid();
        }
        var value = body.get("safetyStockQuantity");
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < 0) {
            throw invalid();
        }
        return new SafetyStock(value.asInt());
    }

    private static ApiProblem invalid() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "안전재고 수량은 0 이상의 정수로 입력해 주세요.");
    }
}
