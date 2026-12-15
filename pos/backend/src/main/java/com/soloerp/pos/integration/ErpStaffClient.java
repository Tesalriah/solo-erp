package com.soloerp.pos.integration;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonProperty;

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
public class ErpStaffClient {
    private static final String SCOPE = "pos-staff:read";
    private static final Duration TOKEN_SKEW = Duration.ofSeconds(5);

    public enum Access {
        ALLOWED, DENIED, UNAVAILABLE
    }

    private final RestClient http;
    private final String clientId;
    private final String clientSecret;
    private volatile CachedToken cached;

    public ErpStaffClient(@Value("${pos.erp.url}") String url, @Value("${pos.erp.client-id}") String clientId,
                          @Value("${pos.erp.client-secret}") String clientSecret) {
        var httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.http = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    // ERP에서 직원의 재직과 매장 소속을 호출마다 확인한다. 서비스 토큰만 재사용한다.
    public Access lookup(String employeeCode, String locationId) {
        if (clientId.isBlank() || clientSecret.isBlank()) {
            return Access.UNAVAILABLE;
        }
        try {
            var token = token();
            try {
                return lookup(employeeCode, locationId, token);
            } catch (RestClientResponseException rejected) {
                if (!HttpStatus.UNAUTHORIZED.equals(rejected.getStatusCode())) {
                    throw rejected;
                }
                // ERP가 캐시된 토큰을 거절하면 한 번만 새 토큰으로 확인한다.
                invalidate(token);
                return lookup(employeeCode, locationId, token());
            }
        } catch (TokenUnavailable unavailable) {
            return Access.UNAVAILABLE;
        } catch (RestClientResponseException denied) {
            return HttpStatus.FORBIDDEN.equals(denied.getStatusCode()) || HttpStatus.NOT_FOUND.equals(denied.getStatusCode())
                    ? Access.DENIED : Access.UNAVAILABLE;
        } catch (RestClientException unavailable) {
            return Access.UNAVAILABLE;
        }
    }

    private Access lookup(String employeeCode, String locationId, CachedToken token) {
        var response = http.get().uri(uri -> uri.pathSegment("api", "v1", "employees", employeeCode, "pos-access")
                        .queryParam("locationId", locationId).build())
                .headers(headers -> headers.setBearerAuth(token.value())).accept(MediaType.APPLICATION_JSON)
                .retrieve().body(Membership.class);
        if (response == null || !employeeCode.equalsIgnoreCase(response.employeeCode())
                || !locationId.equalsIgnoreCase(response.locationId())) {
            return Access.UNAVAILABLE;
        }
        return "ACTIVE".equals(response.employmentStatus()) ? Access.ALLOWED : Access.DENIED;
    }

    private CachedToken token() {
        var available = cached;
        return valid(available) ? available : refresh();
    }

    // 동시에 로그인하더라도 유효한 토큰 한 건을 공유한다.
    private synchronized CachedToken refresh() throws TokenUnavailable {
        if (valid(cached)) {
            return cached;
        }
        try {
            var form = new LinkedMultiValueMap<String, String>();
            form.add("grant_type", "client_credentials");
            form.add("scope", SCOPE);
            var requestedAt = Instant.now();
            var issued = http.post().uri("/oauth2/token").headers(headers -> headers.setBasicAuth(clientId, clientSecret))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(TokenReply.class);
            if (issued == null || issued.accessToken() == null || issued.accessToken().isBlank()
                    || !"Bearer".equalsIgnoreCase(issued.tokenType()) || issued.expiresIn() <= 0) {
                throw new TokenUnavailable();
            }
            cached = new CachedToken(issued.accessToken(), requestedAt.plusSeconds(issued.expiresIn()));
            return cached;
        } catch (RestClientException failure) {
            throw new TokenUnavailable();
        }
    }

    private synchronized void invalidate(CachedToken used) {
        if (cached == used) {
            cached = null;
        }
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

    private record Membership(String employeeCode, String employmentStatus, String locationId) {
    }

    private static class TokenUnavailable extends RuntimeException {
    }
}
