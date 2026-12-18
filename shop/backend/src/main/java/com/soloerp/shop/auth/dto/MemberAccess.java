package com.soloerp.shop.auth.dto;

/** 고객 접근용 JWT와 만료 초 및 로그인한 계정의 프로필을 반환한다. */
public record MemberAccess(String accessToken, String tokenType, long expiresIn, MemberIdentity member) {
}