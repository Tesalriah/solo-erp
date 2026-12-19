package com.soloerp.shop.order.dto;

import com.soloerp.shop.web.ShopApiProblem;
import tools.jackson.databind.JsonNode;

/** 취소 요청에 저장할 고객의 선택 입력이다. */
public record UserCancel(String reason) {
    public static UserCancel from(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw ShopApiProblem.INVALID_BODY.exception();
        }
        if (body.isEmpty()) {
            return new UserCancel(null);
        }
        var reason = body.path("reason");
        if (body.size() != 1 || !reason.isString()) {
            throw ShopApiProblem.INVALID_BODY.exception();
        }
        var text = reason.asString();
        if (text.isBlank() || text.codePointCount(0, text.length()) > 512) {
            throw ShopApiProblem.INVALID_BODY.exception();
        }
        return new UserCancel(text);
    }
}
