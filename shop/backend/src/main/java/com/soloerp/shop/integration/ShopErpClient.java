package com.soloerp.shop.integration;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.function.Function;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.soloerp.shop.web.ShopApiProblem;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
class ShopErpClient {
    private final RestClient http;
    private final String clientId;
    private final String secret;
    private final HashMap<String, Token> tokens = new HashMap<>();

    ShopErpClient(@Value("${shop.erp.url}") String url, @Value("${shop.erp.client-id}") String clientId,
                  @Value("${shop.erp.client-secret}") String secret) {
        var request = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        request.setReadTimeout(Duration.ofSeconds(3));
        this.http = RestClient.builder().baseUrl(url).requestFactory(request).build();
        this.clientId = clientId;
        this.secret = secret;
    }

    // 401을 반환한 ERP 요청만 해당 scope의 토큰을 갱신해 한 번 더 전송한다.
    <T> T request(String scope, Function<RestClient, RestClient.RequestHeadersSpec<?>> request, Class<T> type) {
        return withToken(scope, request, spec -> {
            var body = spec.retrieve().body(type);
            if (body == null) {
                throw ShopApiProblem.ERP_UNAVAILABLE.exception();
            }
            return body;
        });
    }

    void delete(String scope, Function<RestClient, RestClient.RequestHeadersSpec<?>> request) {
        withToken(scope, request, spec -> {
            if (!HttpStatus.NO_CONTENT.equals(spec.retrieve().toBodilessEntity().getStatusCode())) {
                throw ShopApiProblem.ERP_UNAVAILABLE.exception();
            }
            return null;
        });
    }

    private <T> T withToken(String scope, Function<RestClient, RestClient.RequestHeadersSpec<?>> request,
                            Function<RestClient.RequestHeadersSpec<?>, T> receive) {
        var used = token(scope);
        try {
            return receive.apply(authorize(request.apply(http), used));
        } catch (RestClientResponseException error) {
            if (!HttpStatus.UNAUTHORIZED.equals(error.getStatusCode())) {
                throw error;
            }
            invalidate(scope, used);
            return receive.apply(authorize(request.apply(http), token(scope)));
        }
    }

    private static RestClient.RequestHeadersSpec<?> authorize(RestClient.RequestHeadersSpec<?> request, Token access) {
        return request.headers(headers -> headers.setBearerAuth(access.value())).accept(MediaType.APPLICATION_JSON);
    }

    private synchronized void invalidate(String scope, Token used) {
        tokens.remove(scope, used);
    }

    // ERP 서비스 자격증명은 발급 시에만 사용하고 scope가 같은 JWT를 만료 전에 재사용한다.
    private synchronized Token token(String scope) {
        var cached = tokens.get(scope);
        if (cached != null && cached.expiresAt().isAfter(Instant.now().plusSeconds(5))) {
            return cached;
        }
        if (clientId.isBlank() || secret.isBlank()) {
            throw ShopApiProblem.ERP_CREDENTIALS_REJECTED.exception();
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("scope", scope);
        var started = Instant.now();
        try {
            var reply = http.post().uri("/oauth2/token").headers(headers -> headers.setBasicAuth(clientId, secret))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(TokenReply.class);
            if (reply == null || reply.accessToken() == null || reply.accessToken().isBlank()
                    || !"Bearer".equalsIgnoreCase(reply.tokenType()) || reply.seconds() <= 0 || !scope.equals(reply.scope())) {
                throw ShopApiProblem.ERP_UNAVAILABLE.exception();
            }
            var token = new Token(reply.accessToken(), started.plusSeconds(reply.seconds()));
            tokens.put(scope, token);
            return token;
        } catch (RestClientResponseException failure) {
            int status = failure.getStatusCode().value();
            if (failure.getStatusCode().is4xxClientError() && status != 408 && status != 429) {
                throw ShopApiProblem.ERP_CREDENTIALS_REJECTED.exception();
            }
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        } catch (RestClientException unavailable) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
    }

    private record Token(String value, Instant expiresAt) {
    }

    private record TokenReply(@JsonProperty("access_token") String accessToken,
                              @JsonProperty("token_type") String tokenType,
                              @JsonProperty("expires_in") int seconds, String scope) {
    }
}