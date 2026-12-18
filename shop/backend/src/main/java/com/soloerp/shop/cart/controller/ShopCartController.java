package com.soloerp.shop.cart.controller;

import com.soloerp.shop.cart.dto.Cart;
import com.soloerp.shop.cart.dto.CartQuantity;
import com.soloerp.shop.cart.service.ShopCarts;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/cart")
class ShopCartController {
    private final ShopCarts carts;

    ShopCartController(ShopCarts carts) {
        this.carts = carts;
    }

    // 장바구니 회원은 요청의 별도 식별자 대신 검증된 고객 JWT에서 얻는다.
    @GetMapping
    Cart cart(@AuthenticationPrincipal Jwt customer) {
        return carts.get(Long.parseLong(customer.getSubject()));
    }

    // 품목 추가와 수량 수정은 동일한 수량 설정 요청으로 처리한다.
    @PutMapping("/items/{skuId}")
    Cart setQuantity(@AuthenticationPrincipal Jwt customer, @PathVariable String skuId, @RequestBody JsonNode input) {
        return carts.put(Long.parseLong(customer.getSubject()), skuId, CartQuantity.from(input).quantity());
    }

    // 품절·판매 중지와 관계없이 본인 장바구니에서 해당 품목을 제거한다.
    @DeleteMapping("/items/{skuId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Jwt customer, @PathVariable String skuId) {
        carts.delete(Long.parseLong(customer.getSubject()), skuId);
    }
}