package com.soloerp.erp.integrationauth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** OAuth 토큰 응답의 필드 이름과 만료 시간을 공개 계약에 맞춘다. */
public record ServiceTokenResponse(@JsonProperty("access_token") String accessToken,
                                   @JsonProperty("token_type") String tokenType,
                                   @JsonProperty("expires_in") int expiresIn,
                                   String scope) {
}
