package com.soloerp.shop.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 가입과 로그인에서 받는 회원 입력이다. 비밀번호에는 공백 제거를 적용하지 않는다. */
public final class MemberCredentials {
    private MemberCredentials() {
    }

    public record Register(@NotBlank @Email @Size(max = 254) String email,
                           @NotBlank @Size(min = 12, max = 128) String password,
                           @NotBlank @Size(max = 160) String displayName) {
    }

    public record Login(@NotBlank @Email @Size(max = 254) String email,
                        @NotBlank @Size(max = 128) String password) {
    }
}