package com.soloerp.shop.web;

import org.springframework.http.HttpStatus;

/** Shop API가 공개하는 상태와 오류 코드다. */
public enum ShopApiProblem {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "상품 검색 조건을 확인해 주세요."),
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
