package com.soloerp.erp.transfer.dto;

import java.util.Set;

import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;

import tools.jackson.databind.JsonNode;

/** 이동 승인 또는 반려와 선택한 사유다. */
public record TransferDecision(String action, String reason) {
    public static TransferDecision from(JsonNode body) {
        if (body == null || !body.isObject() || !Set.of("action", "reason").containsAll(body.propertyNames())
                || !body.path("action").isString()) {
            throw invalid();
        }
        var action = body.get("action").stringValue();
        var reason = body.get("reason");
        if (!Set.of("APPROVE", "REJECT").contains(action) || (reason != null && (!reason.isString()
                || reason.stringValue().isBlank()
                || reason.stringValue().codePointCount(0, reason.stringValue().length()) > 512))) {
            throw invalid();
        }
        return new TransferDecision(action, reason == null ? null : reason.stringValue().strip());
    }

    private static ApiProblem invalid() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "이동 승인 또는 반려 내용을 확인해 주세요.");
    }
}
