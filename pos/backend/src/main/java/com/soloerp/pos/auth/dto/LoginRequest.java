package com.soloerp.pos.auth.dto;

import com.soloerp.pos.web.PosApiProblem;
import tools.jackson.databind.JsonNode;

/** 계약에 허용된 문자열 자격증명 두 개를 읽는다. */
public record LoginRequest(String loginId, String password) {
    public static LoginRequest from(JsonNode body) {
        if (!body.isObject() || body.size() != 2) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
        return new LoginRequest(text(body.path("loginId"), 160), text(body.path("password"), 128));
    }

    private static String text(JsonNode field, int maxLength) {
        if (!field.isString() || field.asString().isEmpty() || field.asString().length() > maxLength) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
        return field.asString();
    }

    @Override
    public String toString() {
        return "LoginRequest[credentials omitted]";
    }
}
