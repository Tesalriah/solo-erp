package com.soloerp.erp.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

public record LoginRequest(@NotEmpty @Size(max = 160) String loginId,
                    @NotEmpty @Size(max = 128) @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
                    String password) {
    @Override
    public String toString() {
        return "LoginRequest[credentials omitted]";
    }
}
