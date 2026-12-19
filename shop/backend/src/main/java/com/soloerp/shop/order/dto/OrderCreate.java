package com.soloerp.shop.order.dto;

import java.util.regex.Pattern;

import com.soloerp.shop.web.ShopApiProblem;
import tools.jackson.databind.JsonNode;

/** 주문의 품목과 단가는 서버가 결정하며 본문에는 고객 주문 식별자만 받는다. */
public record OrderCreate(String clientOrderId) {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    public static OrderCreate from(JsonNode body) {
        if (body == null || !body.isObject() || body.size() != 1 || !body.path("clientOrderId").isString()) {
            throw ShopApiProblem.INVALID_ORDER_INPUT.exception();
        }
        return new OrderCreate(id(body.path("clientOrderId").asString()));
    }

    public static String id(String value) {
        if (value == null || !ID.matcher(value).matches()) {
            throw ShopApiProblem.INVALID_ORDER_INPUT.exception();
        }
        return value;
    }

    public static String key(String value) {
        if (value == null || value.isBlank() || value.codePointCount(0, value.length()) > 64) {
            throw ShopApiProblem.INVALID_ORDER_INPUT.exception();
        }
        return value;
    }
}