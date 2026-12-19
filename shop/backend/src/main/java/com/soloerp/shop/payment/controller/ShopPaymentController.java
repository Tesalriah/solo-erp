package com.soloerp.shop.payment.controller;

import com.soloerp.shop.order.dto.OrderCreate;
import com.soloerp.shop.payment.dto.ShopPayment;
import com.soloerp.shop.payment.service.ShopPayments;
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
@RequestMapping("/api/v1/orders/{orderId}/payments")
class ShopPaymentController {
    private final ShopPayments payments;

    ShopPaymentController(ShopPayments payments) {
        this.payments = payments;
    }

    // 결제 금액은 서버가 주문 스냅샷으로 결정한다. 요청에는 고객 결제 식별자만 받는다.
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ShopPayment pay(@AuthenticationPrincipal Jwt customer, @PathVariable long orderId,
                    @RequestHeader(name = "Idempotency-Key", required = false) String key, @RequestBody JsonNode body) {
        if (body == null || !body.isObject() || body.size() != 1 || !body.path("clientPaymentId").isString()) {
            throw ShopApiProblem.INVALID_PAYMENT_INPUT.exception();
        }
        return payments.pay(member(customer), orderId, OrderCreate.key(key), OrderCreate.id(body.path("clientPaymentId").asString()));
    }

    // 결제 응답이 유실되면 고객 결제 식별자로 기존 결과를 확인한다.
    @GetMapping
    ShopPayment.Page list(@AuthenticationPrincipal Jwt customer, @PathVariable long orderId,
                          @RequestParam(required = false) String clientPaymentId,
                          @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw ShopApiProblem.INVALID_PAYMENT_INPUT.exception();
        }
        return payments.list(member(customer), orderId, clientPaymentId == null ? null : OrderCreate.id(clientPaymentId), page, size);
    }

    @GetMapping("/{paymentId}")
    ShopPayment detail(@AuthenticationPrincipal Jwt customer, @PathVariable long orderId, @PathVariable long paymentId) {
        return payments.detail(member(customer), orderId, paymentId);
    }

    private static long member(Jwt customer) {
        return Long.parseLong(customer.getSubject());
    }
}