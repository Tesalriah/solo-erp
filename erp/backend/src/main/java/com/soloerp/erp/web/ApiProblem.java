package com.soloerp.erp.web;

import org.springframework.http.HttpStatus;

/** 응답에 공개할 업무 오류 정보만 담는다. */
public class ApiProblem extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public ApiProblem(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
