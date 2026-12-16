package com.soloerp.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class ShopCatalogIntegrationTests {
    private static final AtomicInteger TOKEN_CALLS = new AtomicInteger();
    private static final AtomicInteger PRODUCT_CALLS = new AtomicInteger();
    private static final AtomicInteger RESOURCE_STATUS = new AtomicInteger(200);
    private static final AtomicInteger REQUIRED_TOKEN = new AtomicInteger(1);
    private static final String PRODUCT = """
            {"productId":"10","name":"변형 상품","categoryId":"12","seasonId":null,"skus":[
              {"skuId":"TEST-M","barcode":null,"color":"네이비","size":"M","basePrice":"12500","purchaseCost":"1000"}]}
            """;
    private static final HttpServer ERP = startErp();

    @Container
    static final MySQLContainer mysql = new MySQLContainer("mysql:8.4").withDatabaseName("shop_catalog");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper json;

    private final HttpClient http = HttpClient.newHttpClient();

    // 별도 Shop DB와 ERP 모의 HTTP 서버를 연결한다.
    @DynamicPropertySource
    static void config(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", mysql::getJdbcUrl);
        properties.add("spring.datasource.username", mysql::getUsername);
        properties.add("spring.datasource.password", mysql::getPassword);
        properties.add("shop.erp.url", () -> "http://127.0.0.1:" + ERP.getAddress().getPort());
        properties.add("shop.erp.client-id", () -> "shop-test");
        properties.add("shop.erp.client-secret", () -> "fixture-secret");
    }

    @AfterAll
    static void stop() {
        ERP.stop(0);
    }

    // 방문자 조회에서 검색 URI와 공개 응답만 전달하고 서비스 토큰을 재사용·갱신한다.
    @Test
    void servesPublicCatalogWithScopedTokenAndNoInternalFields() throws Exception {
        var list = get("/api/v1/products?q=A%2BB%26C&categoryId=12&page=1&size=5");
        assertEquals(200, list.statusCode(), list.body());
        var payload = json.readTree(list.body());
        assertEquals(1, payload.path("page").asInt());
        var variant = payload.path("items").get(0).path("skus").get(0);
        assertEquals("12500", variant.path("basePrice").asString());
        assertFalse(variant.has("purchaseCost"));
        assertEquals(1, TOKEN_CALLS.get());

        var item = get("/api/v1/products/10");
        assertEquals(200, item.statusCode(), item.body());
        assertEquals(payload.path("items").get(0), json.readTree(item.body()));
        assertEquals(1, TOKEN_CALLS.get());
        REQUIRED_TOKEN.set(2);
        assertEquals(200, get("/api/v1/products/10").statusCode());
        assertEquals(2, TOKEN_CALLS.get());

        assertError(get("/api/v1/products/99"), 404, "NOT_FOUND");
        RESOURCE_STATUS.set(503);
        var unavailable = get("/api/v1/products");
        assertError(unavailable, 503, "ERP_UNAVAILABLE");
        assertFalse(unavailable.body().contains("upstream"));
    }

    // ERP를 호출하기 전에 판매 목록·상세의 입력 오류를 거절한다.
    @Test
    void validatesProductFiltersBeforeFetchingTheCatalog() throws Exception {
        int before = PRODUCT_CALLS.get();
        assertError(get("/api/v1/products?size=101"), 400, "VALIDATION_FAILED");
        assertError(get("/api/v1/products?categoryId=invalid"), 400, "VALIDATION_FAILED");
        assertError(get("/api/v1/products/undefined"), 404, "NOT_FOUND");
        assertEquals(before, PRODUCT_CALLS.get());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private void assertError(HttpResponse<String> response, int status, String code) {
        assertEquals(status, response.statusCode(), response.body());
        var error = json.readTree(response.body());
        assertEquals(code, error.path("code").asString());
        assertEquals(error.path("traceId").asString(), response.headers().firstValue("X-Trace-Id").orElseThrow());
    }

    private static HttpServer startErp() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/oauth2/token", request -> {
                String basic = "Basic " + Base64.getEncoder().encodeToString("shop-test:fixture-secret".getBytes(StandardCharsets.UTF_8));
                String form = URLDecoder.decode(new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8),
                        StandardCharsets.UTF_8);
                if (!basic.equals(request.getRequestHeaders().getFirst("Authorization"))
                        || !form.contains("grant_type=client_credentials") || !form.contains("scope=catalog:read")) {
                    send(request, 403, "{}");
                    return;
                }
                send(request, 200, """
                        {"access_token":"token-%d","token_type":"Bearer","expires_in":300,"scope":"catalog:read"}
                        """.formatted(TOKEN_CALLS.incrementAndGet()));
            });
            server.createContext("/api/v1/products", request -> {
                PRODUCT_CALLS.incrementAndGet();
                if (!("Bearer token-" + REQUIRED_TOKEN.get()).equals(request.getRequestHeaders().getFirst("Authorization"))) {
                    send(request, 401, "{}");
                } else if (RESOURCE_STATUS.get() != 200) {
                    send(request, RESOURCE_STATUS.get(), "{\"message\":\"upstream failure\"}");
                } else if (request.getRequestURI().getPath().endsWith("/99")) {
                    send(request, 404, "{}");
                } else if (request.getRequestURI().getPath().endsWith("/10")) {
                    send(request, 200, PRODUCT);
                } else {
                    var query = request.getRequestURI().getRawQuery();
                    if (!query.contains("q=A%2BB%26C") || !query.contains("categoryId=12")) {
                        send(request, 400, "{}");
                        return;
                    }
                    send(request, 200, "{\"items\":[" + PRODUCT + "],\"page\":1,\"size\":5,\"hasNext\":false}");
                }
            });
            server.start();
            return server;
        } catch (IOException error) {
            throw new IllegalStateException("모의 ERP 서버를 기동할 수 없습니다.", error);
        }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        try (exchange) {
            byte[] data = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, data.length);
            exchange.getResponseBody().write(data);
        }
    }
}
