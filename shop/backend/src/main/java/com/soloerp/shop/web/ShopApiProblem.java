package com.soloerp.shop.web;

import org.springframework.http.HttpStatus;

/** Shop API가 공개하는 상태와 오류 코드다. */
public enum ShopApiProblem {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "상품 검색 조건을 확인해 주세요."),
    INVALID_BODY(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "요청 본문의 입력을 확인해 주세요."),
    INVALID_MEMBER_LOGIN(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "이메일 또는 비밀번호를 확인해 주세요."),
    MEMBER_EMAIL_CONFLICT(HttpStatus.CONFLICT, "MEMBER_EMAIL_CONFLICT", "이미 가입된 이메일입니다."),
    CUSTOMER_AUTH_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "CUSTOMER_AUTH_UNAVAILABLE", "회원 인증을 잠시 후 다시 시도해 주세요."),
    INVALID_CART_INPUT(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "장바구니 품목과 수량을 확인해 주세요."),
    CART_LIMIT_EXCEEDED(HttpStatus.CONFLICT, "QUANTITY_LIMIT_EXCEEDED", "장바구니에는 서로 다른 품목을 최대 100개까지 담을 수 있습니다."),
    PRODUCT_NOT_FOUND(HttpStatus.NOT_FOUND, "NOT_FOUND", "판매 가능한 상품을 찾을 수 없습니다."),
    ERP_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "ERP_UNAVAILABLE", "상품 정보를 잠시 후 다시 확인해 주세요.");

    final HttpStatus status;
    final String code;
    final String message;

    ShopApiProblem(HttpStatus status, String code, String message) {
        this.status = status;
        this.code = code;
        this.message = message;
    }

    public Failure exception() {
        return new Failure(this);
    }

    public static final class Failure extends RuntimeException {
        final ShopApiProblem problem;

        Failure(ShopApiProblem problem) {
            super(problem.message);
            this.problem = problem;
        }
    }
}
