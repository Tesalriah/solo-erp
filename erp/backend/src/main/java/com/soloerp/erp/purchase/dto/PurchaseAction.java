package com.soloerp.erp.purchase.dto;

import java.util.Set;

import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;

import tools.jackson.databind.JsonNode;

/** 발주 상태를 변경할 행위와 선택한 사유를 받는다. */
public record PurchaseAction(Action action, String reason) {
    private static final Set<String> FIELDS = Set.of("action", "reason");

    public enum Action {
        SUBMIT, APPROVE, REJECT, CONFIRM, CANCEL_REMAINDER
    }

    public static PurchaseAction from(JsonNode json) {
        if (json == null || !json.isObject() || !FIELDS.containsAll(json.propertyNames())
                || !json.path("action").isString()) {
            throw invalid();
        }
        var reason = json.get("reason");
        if (reason != null && (!reason.isString() || reason.stringValue().isBlank()
                || reason.stringValue().codePointCount(0, reason.stringValue().length()) > 512)) {
            throw invalid();
        }
        try {
            return new PurchaseAction(Action.valueOf(json.get("action").stringValue()),
                    reason == null ? null : reason.stringValue().strip());
        } catch (IllegalArgumentException error) {
            throw invalid();
        }
    }

    private static ApiProblem invalid() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "발주 행위와 사유를 확인해 주세요.");
    }
}
