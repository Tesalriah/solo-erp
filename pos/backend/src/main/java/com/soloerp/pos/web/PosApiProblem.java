package com.soloerp.pos.web;

import org.springframework.http.HttpStatus;

/** 로그인과 보안 필터에서 공통으로 쓰는 HTTP 오류 계약이다. */
public enum PosApiProblem {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "요청 값을 확인해 주세요."),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "인증이 필요합니다."),
    CSRF_INVALID(HttpStatus.FORBIDDEN, "CSRF_INVALID", "CSRF 토큰을 다시 조회해 주세요."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "FORBIDDEN", "접근 권한이 없습니다."),
    SALE_CONFLICT(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "같은 키로 다른 판매 요청이 등록돼 있습니다."),
    RESERVATION_REJECTED(HttpStatus.CONFLICT, "RESERVATION_REJECTED", "요청한 재고를 예약할 수 없습니다."),
    SALE_NOT_FOUND(HttpStatus.NOT_FOUND, "NOT_FOUND", "현재 매장의 판매를 찾을 수 없습니다."),
    SALE_STATE_CONFLICT(HttpStatus.CONFLICT, "STATE_CONFLICT", "현재 판매 상태에서는 요청을 처리할 수 없습니다."),
    RETURN_WINDOW_EXPIRED(HttpStatus.CONFLICT, "RETURN_WINDOW_EXPIRED", "반품 접수 가능 기간 7일이 지났습니다."),
    RETURN_QUANTITY_EXCEEDED(HttpStatus.CONFLICT, "QUANTITY_LIMIT_EXCEEDED", "원판매에서 반품 가능한 수량을 확인해 주세요."),
    RETURN_NOT_FOUND(HttpStatus.NOT_FOUND, "NOT_FOUND", "현재 매장의 반품을 찾을 수 없습니다."),
    PAYMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "NOT_FOUND", "현재 판매의 결제 내역을 찾을 수 없습니다."),
    STOCK_NOT_FOUND(HttpStatus.NOT_FOUND, "NOT_FOUND", "현재 매장의 SKU 재고를 찾을 수 없습니다."),
    ERP_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "ERP_UNAVAILABLE", "ERP에서 업무 데이터를 확인할 수 없습니다."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "요청을 처리할 수 없습니다.");

    private final HttpStatus status;
    private final String code;
    private final String message;

    PosApiProblem(HttpStatus status, String code, String message) {
        this.status = status;
        this.code = code;
        this.message = message;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public String message() {
        return message;
    }

    public PosApiException exception() {
        return new PosApiException(this);
    }

    public static final class PosApiException extends RuntimeException {
        private final PosApiProblem problem;

        private PosApiException(PosApiProblem problem) {
            super(problem.message());
            this.problem = problem;
        }

        public PosApiProblem problem() {
            return problem;
        }
    }
}
