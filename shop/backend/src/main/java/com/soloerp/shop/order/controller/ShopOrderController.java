package com.soloerp.shop.order.controller;

import java.util.Set;

import com.soloerp.shop.order.dto.OrderCreate;
import com.soloerp.shop.order.dto.ShopOrder;
import com.soloerp.shop.order.dto.UserCancel;
import com.soloerp.shop.order.service.ShopCancellations;
import com.soloerp.shop.order.service.ShopOrders;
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
@RequestMapping("/api/v1/orders")
class ShopOrderController {
    private static final Set<String> STATES = Set.of("PENDING_PAYMENT", "CONFIRMED", "SHIPPED", "CANCEL_PENDING", "CANCELLED");
    private final ShopOrders orders;

    private final ShopCancellations cancellations;

    ShopOrderController(ShopOrders orders, ShopCancellations cancellations) {
        this.orders = orders;
        this.cancellations = cancellations;
    }

    // 인증된 고객의 장바구니로부터 주문과 중앙 물류센터 예약을 생성한다.
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ShopOrder create(@AuthenticationPrincipal Jwt customer,
                     @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                     @RequestBody JsonNode body) {
        return orders.create(Long.parseLong(customer.getSubject()), OrderCreate.key(idempotencyKey),
                OrderCreate.from(body).clientOrderId());
    }

    // 고객 주문 식별자 필터로 응답을 잃은 생성 요청의 확정 결과를 찾을 수 있다.
    @GetMapping
    ShopOrder.Page list(@AuthenticationPrincipal Jwt customer, @RequestParam(required = false) String clientOrderId,
                        @RequestParam(required = false) String status, @RequestParam(defaultValue = "0") String page,
                        @RequestParam(defaultValue = "20") String size) {
        if (status != null && !STATES.contains(status)) {
            throw ShopApiProblem.INVALID_ORDER_INPUT.exception();
        }
        return orders.list(Long.parseLong(customer.getSubject()), clientOrderId == null ? null : OrderCreate.id(clientOrderId),
                status, integer(page, 0, Integer.MAX_VALUE), integer(size, 1, 100));
    }

    // 다른 고객의 주문과 존재하지 않는 주문은 동일한 조회 결과를 반환한다.
    @GetMapping("/{id}")
    ShopOrder detail(@AuthenticationPrincipal Jwt customer, @PathVariable String id) {
        return orders.get(Long.parseLong(customer.getSubject()), id);
    }

    // 고객 주문의 취소를 접수하고 현재 처리 상태를 반환한다.
    @PostMapping("/{id}/cancellations")
    ShopOrder cancel(@AuthenticationPrincipal Jwt customer, @PathVariable String id,
                     @RequestHeader(name = "Idempotency-Key", required = false) String key, @RequestBody JsonNode body) {
        return cancellations.cancel(Long.parseLong(customer.getSubject()), id, OrderCreate.key(key),
                UserCancel.from(body).reason());
    }

    private static int integer(String input, int min, int max) {
        try {
            int value = Integer.parseInt(input);
            if (value >= min && value <= max) {
                return value;
            }
        } catch (NumberFormatException invalid) {
            // 정수 형식과 범위를 동일한 API 오류로 처리한다.
        }
        throw ShopApiProblem.INVALID_ORDER_INPUT.exception();
    }
}