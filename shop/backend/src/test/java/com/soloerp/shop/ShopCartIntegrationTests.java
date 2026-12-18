package com.soloerp.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class ShopCartIntegrationTests {
    private static final String CART = "/api/v1/cart";
    private static final String STOCK_LOCATION = "CART-WH";
    private static final HttpServer ERP = stubErp();
    private static final AtomicInteger A_PRICE = new AtomicInteger(2500);
    private static final AtomicBoolean RETIRED = new AtomicBoolean();

    @Container
    static final MySQLContainer mysql = new MySQLContainer("mysql:8.4").withDatabaseName("shop_cart");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcClient jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    // Shop은 실제 MySQL을 사용하고 ERP HTTP 응답과 OAuth2 scope를 검증용 서버에서 제어한다.
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry p) {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        String encoded = Base64.getEncoder().encodeToString(key);
        p.add("spring.datasource.url", mysql::getJdbcUrl);
        p.add("spring.datasource.username", mysql::getUsername);
        p.add("spring.datasource.password", mysql::getPassword);
        p.add("shop.auth.jwt-key", () -> encoded);
        p.add("shop.erp.url", () -> "http://127.0.0.1:" + ERP.getAddress().getPort());
        p.add("shop.erp.client-id", () -> "shop-cart-fixture");
        p.add("shop.erp.client-secret", () -> "fixture-password");
        p.add("shop.erp.warehouse-code", () -> STOCK_LOCATION);
    }

    @AfterAll
    static void stop() {
        ERP.stop(0);
    }

    // 같은 SKU의 재전송은 양을 더하지 않고, 다른 회원의 토큰으로는 품목을 읽거나 삭제할 수 없다.
    @Test
    void storesQuantitiesForTheBearerOwnerAndShowsCurrentErpStock() throws Exception {
        String first = register("first-cart@example.test");
        String second = register("second-cart@example.test");
        assertEquals(401, response(request("GET", CART, null, null)).statusCode());
        var empty = assertCart(request("GET", CART, null, first));
        assertTrue(empty.path("items").isEmpty());
        assertTrue(empty.hasNonNull("updatedAt"));

        var set = assertCart(request("PUT", CART + "/items/sku-a", "{\"quantity\":2}", first));
        var line = set.path("items").get(0);
        assertEquals("SKU-A", line.path("skuId").asString());
        assertEquals("검수 상품", line.path("productName").asString());
        assertEquals(2, line.path("quantity").asInt());
        assertEquals("2500", line.path("unitPrice").asString());
        assertTrue(line.path("reservationAvailable").asBoolean());
        var retry = assertCart(request("PUT", CART + "/items/SKU-A", "{\"quantity\":2}", first));
        assertEquals(set, retry);
        var more = assertCart(request("PUT", CART + "/items/SKU-A", "{\"quantity\":4}", first));
        assertFalse(more.path("items").get(0).path("reservationAvailable").asBoolean());

        A_PRICE.set(2900);
        assertEquals("2900", assertCart(request("GET", CART, null, first)).path("items").get(0).path("unitPrice").asString());
        assertEquals(204, response(request("DELETE", CART + "/items/SKU-A", null, second)).statusCode());
        assertTrue(assertCart(request("GET", CART, null, second)).path("items").isEmpty());
        assertEquals(4, databaseQuantity("first-cart@example.test", "SKU-A"));
        assertEquals(204, response(request("DELETE", CART + "/items/SKU-A", null, first)).statusCode());
        assertTrue(assertCart(request("GET", CART, null, first)).path("items").isEmpty());
    }

    // 판매 중지 품목은 마지막 표시값으로 삭제할 수 있고, 잘못된 입력·ERP 오류는 새 행을 만들지 않는다.
    @Test
    void keepsRetiredItemsRemovableAndRejectsInvalidOrUnavailableWrites() throws Exception {
        String customer = register("retired-cart@example.test");
        for (String bad : new String[]{"{\"quantity\":0}","{\"quantity\":1.5}","{\"quantity\":2147483648}",
                "{\"quantity\":\"2\"}","{\"quantity\":1,\"memberId\":2}"}) {
            assertEquals(400, response(request("PUT", CART + "/items/RETIRED", bad, customer)).statusCode());
        }
        assertEquals(404, response(request("PUT", CART + "/items/MISSING", "{\"quantity\":1}", customer)).statusCode());
        assertEquals(503, response(request("PUT", CART + "/items/BROKEN", "{\"quantity\":1}", customer)).statusCode());
        assertTrue(assertCart(request("GET", CART, null, customer)).path("items").isEmpty());

        assertCart(request("PUT", CART + "/items/RETIRED", "{\"quantity\":1}", customer));
        RETIRED.set(true);
        var line = assertCart(request("GET", CART, null, customer)).path("items").get(0);
        assertEquals("검수 상품", line.path("productName").asString());
        assertEquals("2500", line.path("unitPrice").asString());
        assertFalse(line.path("reservationAvailable").asBoolean());
        assertEquals(204, response(request("DELETE", CART + "/items/RETIRED", null, customer)).statusCode());
        assertTrue(assertCart(request("GET", CART, null, customer)).path("items").isEmpty());
    }

    // 동시에 같은 SKU를 다른 대소문자로 설정해도 행 하나에 마지막 수량만 저장한다.
    @Test
    void serializesConcurrentSetsOfTheSameSkuInMysql() throws Exception {
        String customer = register("parallel-cart@example.test");
        var upper = http.sendAsync(request("PUT", CART + "/items/PARALLEL", "{\"quantity\":2}", customer),
                HttpResponse.BodyHandlers.ofString());
        var lower = http.sendAsync(request("PUT", CART + "/items/parallel", "{\"quantity\":3}", customer),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, upper.get().statusCode());
        assertEquals(200, lower.get().statusCode());
        int quantity = databaseQuantity("parallel-cart@example.test", "PARALLEL");
        assertTrue(quantity == 2 || quantity == 3);
        assertEquals(1, assertCart(request("GET", CART, null, customer)).path("items").size());
    }

    private int databaseQuantity(String email, String sku) {
        return jdbc.sql("""
                SELECT i.quantity FROM cart_item i JOIN cart c ON c.id = i.cart_id
                JOIN member m ON c.member_id = m.id WHERE m.email = :email AND i.sku_code = :sku
                """).param("email", email).param("sku", sku).query(Integer.class).single();
    }

    private String register(String email) throws Exception {
        String body = json.writeValueAsString(Map.of("email", email, "password", "cart-test-2026", "displayName", "검수 회원"));
        var reply = response(request("POST", "/api/v1/members", body, null));
        assertEquals(201, reply.statusCode(), reply.body());
        return json.readTree(reply.body()).path("accessToken").asString();
    }

    private JsonNode assertCart(HttpRequest request) throws Exception {
        var reply = response(request);
        assertEquals(200, reply.statusCode(), reply.body());
        return json.readTree(reply.body());
    }

    private HttpResponse<String> response(HttpRequest request) throws Exception {
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(String method, String path, String body, String jwt) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (jwt != null) {
            request.header("Authorization", "Bearer " + jwt);
        }
        if (body == null) {
            return request.method(method, HttpRequest.BodyPublishers.noBody()).build();
        }
        return request.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private static HttpServer stubErp() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/oauth2/token", exchange -> {
                var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String scope = param(body, "scope");
                if (!scope.equals("catalog:read") && !scope.equals("inventory:read")) {
                    reply(exchange, 400, "{}");
                    return;
                }
                reply(exchange, 200, """
                        {"access_token":"%s","token_type":"Bearer","expires_in":300,"scope":"%s"}
                        """.formatted(scope, scope));
            });
            server.createContext("/api/v1/products", exchange -> {
                String sku = param(exchange.getRequestURI().getRawQuery(), "q");
                if (!"Bearer catalog:read".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    reply(exchange, 403, "{}");
                    return;
                }
                if ("MISSING".equals(sku) || ("RETIRED".equals(sku) && RETIRED.get())) {
                    reply(exchange, 200, "{\"items\":[],\"page\":0,\"size\":100,\"hasNext\":false}");
                    return;
                }
                int price = "SKU-A".equals(sku) ? A_PRICE.get() : 2500;
                reply(exchange, 200, """
                        {"items":[{"productId":"1","name":"검수 상품","skus":[{"skuId":"%s","basePrice":"%d"}]}],
                         "page":0,"size":100,"hasNext":false}
                        """.formatted(sku, price));
            });
            server.createContext("/api/v1/inventories", exchange -> {
                var query = exchange.getRequestURI().getRawQuery();
                if (!"Bearer inventory:read".equals(exchange.getRequestHeaders().getFirst("Authorization"))
                        || !STOCK_LOCATION.equals(param(query, "locationId"))) {
                    reply(exchange, 403, "{}");
                    return;
                }
                String sku = param(query, "skuId");
                if ("BROKEN".equals(sku)) {
                    reply(exchange, 503, "{}");
                    return;
                }
                reply(exchange, 200, """
                        {"items":[{"skuId":"%s","locationId":"%s","availableQuantity":3,"reservationAvailable":true}],
                         "page":0,"size":2,"hasNext":false}
                        """.formatted(sku, STOCK_LOCATION));
            });
            server.start();
            return server;
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    private static String param(String form, String key) {
        for (String pair : form.split("&")) {
            if (pair.startsWith(key + "=")) {
                return URLDecoder.decode(pair.substring(key.length() + 1), StandardCharsets.UTF_8);
            }
        }
        return "";
    }

    private static void reply(HttpExchange exchange, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }
}