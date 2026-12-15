package com.soloerp.erp.transfer.dto;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;

import tools.jackson.databind.JsonNode;

/** 초과 또는 손실 수량을 조정하기 위한 요청이다. */
public record TransferExceptionCreate(String exceptionRequestId, String skuId, Type type, int quantity, String reason) {
    public enum Type {
        TRANSIT_LOSS, EXCESS_ADJUSTMENT
    }

    public static TransferExceptionCreate from(JsonNode value) {
        if (value == null || !value.isObject() || !Set.of("exceptionRequestId", "skuId", "type", "quantity", "reason")
                .equals(new HashSet<>(value.propertyNames()))) {
            throw invalid();
        }
        var quantity = value.get("quantity");
        String reason = text(value, "reason");
        if (!quantity.isIntegralNumber() || !quantity.canConvertToInt() || quantity.asInt() <= 0 || reason.isBlank()
                || reason.codePointCount(0, reason.length()) > 512) {
            throw invalid();
        }
        try {
            return new TransferExceptionCreate(CatalogInput.code(text(value, "exceptionRequestId"), "exceptionRequestId"),
                    CatalogInput.code(text(value, "skuId"), "skuId").toUpperCase(Locale.ROOT),
                    Type.valueOf(text(value, "type")), quantity.asInt(), reason.strip());
        } catch (IllegalArgumentException error) {
            throw invalid();
        }
    }

    private static String text(JsonNode value, String field) {
        if (!value.get(field).isString()) {
            throw invalid();
        }
        return value.get(field).stringValue();
    }

    private static ApiProblem invalid() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "이동 예외 유형과 수량·사유를 확인해 주세요.");
    }
}
