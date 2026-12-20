package com.soloerp.shop.returns.controller;

import com.soloerp.shop.order.dto.OrderCreate;
import com.soloerp.shop.returns.dto.ShopReturn;
import com.soloerp.shop.returns.service.ShopReturns;
import com.soloerp.shop.web.ShopApiProblem;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/orders/{orderId}/returns")
class ShopReturnController {
    private final ShopReturns returns;

    ShopReturnController(ShopReturns returns) {
        this.returns = returns;
    }

    // 고객이 소유한 출고 주문의 반품을 ERP에 접수한다.
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ShopReturn create(@AuthenticationPrincipal Jwt customer, @PathVariable String orderId,
                      @RequestHeader(name = "Idempotency-Key", required = false) String key, @RequestBody JsonNode body) {
        return returns.create(member(customer), orderId, OrderCreate.key(key), ShopReturn.Request.from(body));
    }

    // 본인 주문의 목록을 보거나 고객 반품 식별자로 최신 검수 결과를 좁혀 조회한다.
    @GetMapping
    ShopReturn.Page list(@AuthenticationPrincipal Jwt customer, @PathVariable String orderId,
                         @RequestParam(required = false) String clientReturnId, @RequestParam(defaultValue = "0") String page,
                         @RequestParam(defaultValue = "20") String size) {
        return returns.list(member(customer), orderId, clientReturnId == null ? null : ShopReturn.code(clientReturnId),
                integer(page, 0, Integer.MAX_VALUE), integer(size, 1, 100));
    }

    // 단건 조회는 반품이 같은 주문에 속하는지 확인하고 ERP 검수 상태를 읽는다.
    @GetMapping("/{returnId}")
    ShopReturn detail(@AuthenticationPrincipal Jwt customer, @PathVariable String orderId, @PathVariable String returnId) {
        return returns.detail(member(customer), orderId, returnId);
    }

    private static long member(Jwt customer) {
        return Long.parseLong(customer.getSubject());
    }

    private static int integer(String value, int min, int max) {
        try {
            int parsed = Integer.parseInt(value);
            if (parsed >= min && parsed <= max) {
                return parsed;
            }
        } catch (NumberFormatException invalid) {
            // 형식과 범위 오류는 동일한 검증 오류로 응답한다.
        }
        throw ShopApiProblem.INVALID_RETURN_INPUT.exception();
    }
}
