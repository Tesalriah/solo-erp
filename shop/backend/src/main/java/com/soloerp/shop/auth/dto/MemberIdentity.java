package com.soloerp.shop.auth.dto;

/** Shop이 발급한 회원 식별자와 고객에게 공개 가능한 프로필이다. */
public record MemberIdentity(String memberId, String email, String displayName) {
}