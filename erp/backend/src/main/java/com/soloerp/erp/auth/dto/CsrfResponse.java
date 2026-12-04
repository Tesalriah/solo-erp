package com.soloerp.erp.auth.dto;

/** 변경 요청의 X-CSRF-Token 헤더에 넣을 토큰. 로그인 성공 후 다시 발급받는다. */
public record CsrfResponse(String token) {
}
