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
    INVALID_ORDER_INPUT(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "주문 식별자, 멱등 키 또는 장바구니 품목을 확인해 주세요."),
    ORDER_NOT_FOUND(HttpStatus.NOT_FOUND, "NOT_FOUND", "주문을 찾을 수 없습니다."),
    ORDER_CART_CHANGED(HttpStatus.CONFLICT, "STATE_CONFLICT", "장바구니가 변경됐습니다. 다시 확인해 주세요."),
    ORDER_IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "같은 주문 키에 다른 주문 식별자가 등록돼 있습니다."),
    ORDER_IN_PROGRESS(HttpStatus.CONFLICT, "OPERATION_IN_PROGRESS", "같은 주문의 재고 예약 결과를 확인하고 있습니다."),
    ORDER_STOCK_NOT_FOUND(HttpStatus.CONFLICT, "RESERVATION_REJECTED", "판매 가능한 상품 또는 물류센터 재고를 찾을 수 없습니다."),
    ORDER_STOCK_SHORTAGE(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK", "요청한 상품의 가용재고가 부족합니다."),
    ORDER_STOCK_HELD(HttpStatus.CONFLICT, "RESERVATION_ON_HOLD", "재고 확인이 완료된 뒤 다시 시도해 주세요."),
    ORDER_RESERVATION_EXPIRED(HttpStatus.CONFLICT, "RESERVATION_EXPIRED", "재고 예약이 만료됐습니다."),
    CANCELLATION_IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "같은 취소 요청의 주문과 사유를 확인해 주세요."),
    CANCELLATION_AFTER_SHIPMENT(HttpStatus.CONFLICT, "STATE_CONFLICT", "출고된 주문은 반품으로 처리해 주세요."),
    CANCELLATION_PAYMENT_UNVERIFIED(HttpStatus.CONFLICT, "OPERATION_IN_PROGRESS", "결제 결과를 확인한 뒤 취소할 수 있습니다."),
    INVALID_RETURN_INPUT(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "반품 식별자와 품목 수량을 확인해 주세요."),
    RETURN_NOT_FOUND(HttpStatus.NOT_FOUND, "NOT_FOUND", "반품을 찾을 수 없습니다."),
    RETURN_IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "같은 반품 키에 등록된 주문과 요청 내용을 확인해 주세요."),
    RETURN_WINDOW_EXPIRED(HttpStatus.CONFLICT, "RETURN_WINDOW_EXPIRED", "출고 후 반품 접수 기간 7일이 지났습니다."),
    RETURN_QUANTITY_EXCEEDED(HttpStatus.CONFLICT, "QUANTITY_LIMIT_EXCEEDED", "원주문의 반품 가능 품목과 수량을 확인해 주세요."),
    RETURN_STATE_CONFLICT(HttpStatus.CONFLICT, "STATE_CONFLICT", "출고가 확인된 주문만 반품을 접수할 수 있습니다."),
    INVALID_PAYMENT_INPUT(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "결제 식별자와 조회 범위를 확인해 주세요."),
    PAYMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "NOT_FOUND", "결제를 찾을 수 없습니다."),
    PAYMENT_IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "같은 결제 키에 다른 결제 요청이 등록돼 있습니다."),
    PAYMENT_STATE_CONFLICT(HttpStatus.CONFLICT, "STATE_CONFLICT", "현재 주문 상태에서는 새 결제를 처리할 수 없습니다."),
    ERP_CREDENTIALS_REJECTED(HttpStatus.SERVICE_UNAVAILABLE, "ERP_UNAVAILABLE", "ERP 연동을 잠시 후 다시 확인해 주세요."),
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

        public ShopApiProblem problem() {
            return problem;
        }

        Failure(ShopApiProblem problem) {
            super(problem.message);
            this.problem = problem;
        }
    }
}
