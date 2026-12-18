package com.soloerp.shop.cart.dto;

import com.soloerp.shop.web.ShopApiProblem;
import tools.jackson.databind.JsonNode;

/** 기존 수량에 더하지 않고 요청한 양의 정수로 교체한다. */
public record CartQuantity(int quantity) {
    public static CartQuantity from(JsonNode body) {
        if (body == null || !body.isObject() || body.size() != 1) {
            throw ShopApiProblem.INVALID_CART_INPUT.exception();
        }
        var value = body.get("quantity");
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 1) {
            throw ShopApiProblem.INVALID_CART_INPUT.exception();
        }
        return new CartQuantity(value.intValue());
    }
}