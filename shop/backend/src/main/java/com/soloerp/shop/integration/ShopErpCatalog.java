package com.soloerp.shop.integration;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.function.Function;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.soloerp.shop.catalog.dto.ChannelProduct;
import com.soloerp.shop.catalog.dto.ProductSearch;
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
import org.springframework.web.util.UriBuilder;

@Component
public class ShopErpCatalog {
    private static final String SCOPE = "catalog:read";
    private static final String PRODUCTS = "/api/v1/products";
    private final RestClient http;
    private final String clientId;
    private final String secret;
    private volatile Token token;

    ShopErpCatalog(@Value("${shop.erp.url}") String url, @Value("${shop.erp.client-id}") String clientId,
                   @Value("${shop.erp.client-secret}") String secret) {
        var request = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        request.setReadTimeout(Duration.ofSeconds(3));
        this.http = RestClient.builder().baseUrl(url).requestFactory(request).build();
        this.clientId = clientId;
        this.secret = secret;
    }

    public ChannelProduct.Page list(ProductSearch search) {
        var page = request(uri -> {
            var builder = uri.path(PRODUCTS).queryParam("page", search.page()).queryParam("size", search.size());
            var fields = new HashMap<String, String>();
            if (search.query() != null) {
                builder.queryParam("q", "{q}");
                fields.put("q", search.query());
            }
            if (search.category() != null) {
                builder.queryParam("categoryId", "{categoryId}");
                fields.put("categoryId", search.category());
            }
            return builder.build(fields);
        }, ChannelProduct.Page.class, false);
        if (page.items() == null || page.items().size() > search.size()
                || page.size() != search.size() || page.page() != search.page()) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
        return page;
    }

    public ChannelProduct detail(String productId) {
        var product = request(uri -> uri.path(PRODUCTS).pathSegment("{id}").build(productId), ChannelProduct.class, true);
        if (!productId.equals(product.productId()) || product.skus() == null || product.skus().isEmpty()) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
        return product;
    }

    // 리소스 서버가 토큰을 거부했을 때만 토큰을 새로 받고 한 번 더 조회한다.
    private <T> T request(Function<UriBuilder, URI> uri, Class<T> type, boolean detail) {
        var used = token();
        try {
            try {
                return get(uri, type, used);
            } catch (RestClientResponseException unauthorized) {
                if (!HttpStatus.UNAUTHORIZED.equals(unauthorized.getStatusCode())) {
                    throw unauthorized;
                }
                invalidate(used);
                return get(uri, type, token());
            }
        } catch (RestClientResponseException unavailable) {
            if (detail && HttpStatus.NOT_FOUND.equals(unavailable.getStatusCode())) {
                throw ShopApiProblem.PRODUCT_NOT_FOUND.exception();
            }
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        } catch (RestClientException unavailable) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
    }

    private <T> T get(Function<UriBuilder, URI> uri, Class<T> type, Token access) {
        var body = http.get().uri(uri).headers(headers -> headers.setBearerAuth(access.value()))
                .accept(MediaType.APPLICATION_JSON).retrieve().body(type);
        if (body == null) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
        return body;
    }

    private Token token() {
        var cached = token;
        return fresh(cached) ? cached : refresh();
    }

    private synchronized void invalidate(Token used) {
        if (token == used) {
            token = null;
        }
    }

    // 서비스 자격증명은 ERP 인증 요청에서만 사용하며 같은 권한의 토큰은 만료 전까지 재사용한다.
    private synchronized Token refresh() {
        if (fresh(token)) {
            return token;
        }
        if (clientId.isBlank() || secret.isBlank()) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
        var request = new LinkedMultiValueMap<String, String>();
        request.add("grant_type", "client_credentials");
        request.add("scope", SCOPE);
        var started = Instant.now();
        try {
            var reply = http.post().uri("/oauth2/token").headers(headers -> headers.setBasicAuth(clientId, secret))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(request).retrieve().body(TokenReply.class);
            if (reply == null || reply.accessToken() == null || reply.accessToken().isBlank()
                    || !"Bearer".equalsIgnoreCase(reply.tokenType()) || reply.seconds() <= 0 || !SCOPE.equals(reply.scope())) {
                throw ShopApiProblem.ERP_UNAVAILABLE.exception();
            }
            token = new Token(reply.accessToken(), started.plusSeconds(reply.seconds()));
            return token;
        } catch (RestClientException unavailable) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
    }

    private static boolean fresh(Token current) {
        return current != null && current.expiresAt().isAfter(Instant.now().plusSeconds(5));
    }

    private record Token(String value, Instant expiresAt) {
    }

    private record TokenReply(@JsonProperty("access_token") String accessToken,
                              @JsonProperty("token_type") String tokenType,
                              @JsonProperty("expires_in") int seconds, String scope) {
    }
}
