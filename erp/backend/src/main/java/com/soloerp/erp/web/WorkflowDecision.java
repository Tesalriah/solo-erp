package com.soloerp.erp.web;

import java.util.Set;

import org.springframework.http.HttpStatus;

import tools.jackson.databind.JsonNode;

/** 업무 승인 또는 반려와 선택한 사유다. */
public record WorkflowDecision(String action, String reason) {
    public static WorkflowDecision from(JsonNode body) {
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
        return new WorkflowDecision(action, reason == null ? null : reason.stringValue().strip());
    }

    private static ApiProblem invalid() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "승인 또는 반려 내용을 확인해 주세요.");
    }
}
