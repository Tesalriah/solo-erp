package com.soloerp.pos.integration;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import com.fasterxml.jackson.annotation.JsonProperty;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriBuilder;

@Component
public class ErpClient {
    private static final Duration TOKEN_SKEW = Duration.ofSeconds(5);

    public static final String STAFF_READ = "pos-staff:read";
    public static final String CATALOG_READ = "catalog:read";
    public static final String INVENTORY_READ = "inventory:read";

    private final RestClient http;
    private final String clientId;
    private final String clientSecret;
    private final ConcurrentHashMap<String, CachedToken> tokens = new ConcurrentHashMap<>();

    public ErpClient(@Value("${pos.erp.url}") String url, @Value("${pos.erp.client-id}") String clientId,
                     @Value("${pos.erp.client-secret}") String clientSecret) {
        var httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.http = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    // 요청에 필요한 범위의 토큰만 사용하고 ERP가 401을 반환하면 한 차례 갱신한다.
    public <T> T get(String scope, Function<UriBuilder, URI> uri, Class<T> type) {
        return withToken(scope, token -> get(token, uri, type));
    }

    // 예약 생성 요청은 로컬 판매 ID에서 파생한 멱등 키로 전달한다.
    public <T> T post(String scope, String path, String key, Object input, Class<T> type) {
        return withToken(scope, token -> http.post().uri(path)
                .headers(headers -> headers.setBearerAuth(token.value())).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .body(input).retrieve().body(type));
    }

    // 예약 해제는 같은 취소 식별자를 ERP 멱등 키로 보낸다.
    public HttpStatusCode delete(String scope, Function<UriBuilder, URI> uri, String key) {
        return withToken(scope, token -> http.delete().uri(uri)
                .headers(headers -> headers.setBearerAuth(token.value())).header("Idempotency-Key", key)
                .retrieve().toBodilessEntity().getStatusCode());
    }

    private <T> T withToken(String scope, Function<CachedToken, T> call) {
        var used = token(scope);
        try {
            return call.apply(used);
        } catch (RestClientResponseException rejected) {
            if (!HttpStatus.UNAUTHORIZED.equals(rejected.getStatusCode())) {
                throw rejected;
            }
            tokens.remove(scope, used);
            return call.apply(token(scope));
        }
    }

    private <T> T get(CachedToken token, Function<UriBuilder, URI> uri, Class<T> type) {
        return http.get().uri(uri).headers(headers -> headers.setBearerAuth(token.value()))
                .accept(MediaType.APPLICATION_JSON).retrieve().body(type);
    }

    private CachedToken token(String scope) {
        var available = tokens.get(scope);
        if (valid(available)) {
            return available;
        }
        // 같은 권한으로 동시에 요청해도 토큰 발급 요청은 한 건만 보낸다.
        return tokens.compute(scope, (key, cached) -> valid(cached) ? cached : fetchToken(key));
    }

    private CachedToken fetchToken(String scope) {
        if (clientId.isBlank() || clientSecret.isBlank()) {
            throw new RestClientException("ERP 서비스 자격증명이 설정되지 않았습니다.");
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("scope", scope);
        var requestedAt = Instant.now();
        TokenReply issued;
        try {
            issued = http.post().uri("/oauth2/token").headers(headers -> headers.setBasicAuth(clientId, clientSecret))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(TokenReply.class);
        } catch (RestClientException failure) {
            // 업무 API의 권한 거절과 서비스 토큰 발급 실패를 구분한다.
            throw new RestClientException("ERP 서비스 토큰을 발급받지 못했습니다.", failure);
        }
        if (issued == null || issued.accessToken() == null || issued.accessToken().isBlank()
                || !"Bearer".equalsIgnoreCase(issued.tokenType()) || issued.expiresIn() <= 0
                || !scope.equals(issued.scope())) {
            throw new RestClientException("ERP 서비스 토큰의 응답이 올바르지 않습니다.");
        }
        return new CachedToken(issued.accessToken(), requestedAt.plusSeconds(issued.expiresIn()));
    }

    private static boolean valid(CachedToken token) {
        return token != null && Instant.now().plus(TOKEN_SKEW).isBefore(token.expiresAt());
    }

    private record CachedToken(String value, Instant expiresAt) {
    }

    private record TokenReply(@JsonProperty("access_token") String accessToken,
                              @JsonProperty("token_type") String tokenType,
                              @JsonProperty("expires_in") int expiresIn,
                              String scope) {
    }
}
