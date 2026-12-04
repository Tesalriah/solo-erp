package com.soloerp.erp.employee.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/** 발급한 로그인 아이디와 비밀번호는 기존 직원 세션 로그인에 사용한다. */
public record AccountCreate(
        @NotEmpty @Size(max = 160) String loginId,
        @NotEmpty @Size(max = 128) @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String password) {

    @Override
    public String toString() {
        return "AccountCreate[credentials omitted]";
    }
}
