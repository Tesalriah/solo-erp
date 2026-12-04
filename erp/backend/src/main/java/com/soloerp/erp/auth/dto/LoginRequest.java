package com.soloerp.erp.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/** ERP 직원 계정에 등록된 로그인 식별자와 비밀번호를 받는다. 비밀번호는 요청에만 사용한다. */
public record LoginRequest(@NotEmpty @Size(max = 160) String loginId,
                    @NotEmpty @Size(max = 128) @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
                    String password) {
    @Override
    public String toString() {
        return "LoginRequest[credentials omitted]";
    }
}
