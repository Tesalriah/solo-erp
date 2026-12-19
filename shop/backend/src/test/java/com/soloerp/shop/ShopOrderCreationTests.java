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
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
class ShopOrderCreationTests {
    private static final String ORDERS = "/api/v1/orders";
    private static final String WAREHOUSE = "ORDERS-WH";
    private static final ObjectMapper STUB_JSON = new ObjectMapper();
    private static final Map<String, String> ALLOCATIONS = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> WRITES = new ConcurrentHashMap<>();
    private static final AtomicInteger CATALOG_PRICE = new AtomicInteger(2500);
    private static final CountDownLatch CLAIMED = new CountDownLatch(1);
    private static final CountDownLatch ALLOW_FINISH = new CountDownLatch(1);
    private static final HttpServer ERP = stubErp();

    @Container
    static final MySQLContainer mysql = new MySQLContainer("mysql:8.4").withDatabaseName("shop_orders");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcClient jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    // Shop은 실제 MySQL을 사용하고 ERP 통신 결과는 장애·경합 상황에 맞춰 제어한다.
    @DynamicPropertySource
    static void config(DynamicPropertyRegistry properties) {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        properties.add("spring.datasource.url", mysql::getJdbcUrl);
        properties.add("spring.datasource.username", mysql::getUsername);
        properties.add("spring.datasource.password", mysql::getPassword);
        properties.add("shop.auth.jwt-key", () -> Base64.getEncoder().encodeToString(key));
        properties.add("shop.erp.url", () -> "http://127.0.0.1:" + ERP.getAddress().getPort());
        properties.add("shop.erp.client-id", () -> "shop-order-fixture");
        properties.add("shop.erp.client-secret", () -> "fixture-password");
        properties.add("shop.erp.warehouse-code", () -> WAREHOUSE);
    }

    @AfterAll
    static void stop() {
        ERP.stop(0);
    }

    // 동일 회원의 키는 다른 요청을 막고 타 회원은 같은 고객 주문 ID를 독립적으로 사용할 수 있다.
    @Test
    void createsAReservationForTheOwnerAtCurrentCatalogPrice() throws Exception {
        String owner = register("owner");
        String other = register("other");
        assertStatus(401, "GET", ORDERS, null, null, null);
        assertStatus(400, "POST", ORDERS, "{\"clientOrderId\":\"MISSING-KEY\"}", owner, null);
        assertStatus(400, "POST", ORDERS, "{\"clientOrderId\":\"EMPTY\"}", owner, "empty-key");
        add(owner, "PRICE", 2);
        add(owner, "NORMAL", 1);
        CATALOG_PRICE.set(3100);

        var order = create(owner, "CLIENT-A", "first-key", 201);
        assertEquals("PENDING_PAYMENT", order.path("status").asString());
        assertEquals("SUCCEEDED", order.path("integrationStatus").asString());
        var expiry = Instant.parse(order.path("reservationExpiresAt").asString());
        assertTrue(expiry.isAfter(Instant.now().plusSeconds(590)) && expiry.isBefore(Instant.now().plusSeconds(601)));
        assertEquals("2500", order.path("items").get(1).path("unitPrice").asString());
        assertEquals("6200", order.path("items").get(0).path("paidAmount").asString());
        assertEquals(order, create(owner, "CLIENT-A", "first-key", 201));
        assertEquals(order, create(owner, "CLIENT-A", "another-key", 201));
        assertEquals("IDEMPOTENCY_CONFLICT", create(owner, "CLIENT-B", "first-key", 409).path("code").asString());
        String id = order.path("orderId").asString();
        assertEquals(order, assertStatus(200, "GET", ORDERS + "/" + id, null, owner, null));
        assertStatus(404, "GET", ORDERS + "/" + id, null, other, null);
        assertTrue(assertStatus(200, "GET", ORDERS + "?clientOrderId=CLIENT-A", null, other, null).path("items").isEmpty());
        assertEquals(order, assertStatus(200, "GET", ORDERS + "?clientOrderId=CLIENT-A", null, owner, null)
                .path("items").get(0));
        assertEquals(1, writes("PRICE"));
        assertEquals(0, jdbc.sql("SELECT COUNT(*) FROM payment").query(Integer.class).single());
        assertEquals(2, assertStatus(200, "GET", "/api/v1/cart", null, owner, null).path("items").size());

        jdbc.sql("UPDATE orders SET status = 'SHIPPED', shipped_at = UTC_TIMESTAMP(6) WHERE id = :id")
                .param("id", Long.parseLong(id)).update();
        assertEquals("SHIPPED", assertStatus(200, "GET", ORDERS + "/" + id, null, owner, null).path("status").asString());
        assertEquals(order, create(owner, "CLIENT-A", "first-key", 201));

        assertTrue(assertStatus(200, "GET", ORDERS + "?status=PENDING_PAYMENT", null, owner, null).path("items").isEmpty());
        assertEquals(id, assertStatus(200, "GET", ORDERS + "?status=SHIPPED", null, owner, null)
                .path("items").get(0).path("orderId").asString());
        assertStatus(400, "GET", ORDERS + "?status=UNKNOWN", null, owner, null);

        add(other, "OTHER", 1);
        assertFalse(id.equals(create(other, "CLIENT-A", "first-key", 201).path("orderId").asString()));
    }

    // ERP가 다품목 요청을 전체 거절하면 주문을 노출하거나 결제를 시작하지 않는다.
    @Test
    void returnsDefinitiveInventoryRejectionWithoutAnAdmittedOrder() throws Exception {
        String token = register("shortage");
        add(token, "GOOD", 1);
        add(token, "LOW", 2);
        String error = create(token, "NO-STOCK", "short-key", 409).path("code").asString();
        assertEquals("INSUFFICIENT_STOCK", error);
        assertEquals(error, create(token, "NO-STOCK", "short-key", 409).path("code").asString());
        assertEquals(1, writes("LOW"));
        assertTrue(assertStatus(200, "GET", ORDERS + "?clientOrderId=NO-STOCK", null, token, null).path("items").isEmpty());
        assertEquals(0, jdbc.sql("""
                SELECT COUNT(*) FROM orders WHERE client_order_id = 'NO-STOCK' AND erp_reservation_id IS NOT NULL
                """).query(Integer.class).single());
    }

    // ERP가 쓰기 후 503을 반환해도 조회로 기존 예약을 복원한다. 경합은 같은 예약을 두 번 호출하지 않는다.
    @Test
    void recoversAnUncertainReservationAndSerializesDuplicateCheckout() throws Exception {
        String uncertain = register("uncertain");
        add(uncertain, "LOST", 1);
        var recovered = create(uncertain, "LOST-REPLY", "lost-key", 201);
        assertEquals("SUCCEEDED", recovered.path("integrationStatus").asString());
        assertEquals(recovered, create(uncertain, "LOST-REPLY", "lost-key", 201));
        assertEquals(1, writes("LOST"));

        String concurrent = register("concurrent");
        add(concurrent, "RACE", 1);
        var first = http.sendAsync(request("POST", ORDERS, "{\"clientOrderId\":\"RACE-ORDER\"}", concurrent, "race-key"),
                HttpResponse.BodyHandlers.ofString());
        try {
            assertTrue(CLAIMED.await(6, TimeUnit.SECONDS));
            assertEquals("OPERATION_IN_PROGRESS", create(concurrent, "RACE-ORDER", "race-key", 409).path("code").asString());
        } finally {
            ALLOW_FINISH.countDown();
        }
        var completed = first.get(8, TimeUnit.SECONDS);
        assertEquals(201, completed.statusCode(), completed.body());
        assertEquals(json.readTree(completed.body()), create(concurrent, "RACE-ORDER", "race-key", 201));
        assertEquals(1, writes("RACE"));
    }

    private static int writes(String sku) {
        return WRITES.get(sku).get();
    }

    private String register(String label) throws Exception {
        String payload = json.writeValueAsString(Map.of("email", label + "@orders.example.test",
                "password", "order-fixture-2026", "displayName", label));
        return assertStatus(201, "POST", "/api/v1/members", payload, null, null).path("accessToken").asString();
    }

    private void add(String token, String sku, int quantity) throws Exception {
        assertStatus(200, "PUT", "/api/v1/cart/items/" + sku, "{\"quantity\":" + quantity + "}", token, null);
    }

    private JsonNode create(String token, String id, String key, int status) throws Exception {
        return assertStatus(status, "POST", ORDERS, "{\"clientOrderId\":\"" + id + "\"}", token, key);
    }

    private JsonNode assertStatus(int status, String method, String path, String body, String token, String key) throws Exception {
        var response = http.send(request(method, path, body, token, key), HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), response.body());
        return response.body().isBlank() ? null : json.readTree(response.body());
    }

    private HttpRequest request(String method, String path, String body, String token, String key) {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        if (key != null) {
            req.header("Idempotency-Key", key);
        }
        if (body == null) {
            return req.method(method, HttpRequest.BodyPublishers.noBody()).build();
        }
        return req.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private static HttpServer stubErp() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/oauth2/token", exchange -> {
                String scope = param(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), "scope");
                reply(exchange, 200, """
                        {"access_token":"%s","token_type":"Bearer","expires_in":300,"scope":"%s"}
                        """.formatted(scope, scope));
            });
            server.createContext("/api/v1/products", exchange -> {
                String sku = param(exchange.getRequestURI().getRawQuery(), "q");
                int price = "PRICE".equals(sku) ? CATALOG_PRICE.get() : 2500;
                reply(exchange, 200, """
                        {"items":[{"productId":"1","name":"상품","skus":[{"skuId":"%s","basePrice":"%d"}]}],
                         "page":0,"size":100,"hasNext":false}
                        """.formatted(sku, price));
            });
            server.createContext("/api/v1/inventories", exchange -> {
                String sku = param(exchange.getRequestURI().getRawQuery(), "skuId");
                reply(exchange, 200, """
                        {"items":[{"skuId":"%s","locationId":"%s","availableQuantity":12,"reservationAvailable":true}],
                         "page":0,"size":2,"hasNext":false}
                        """.formatted(sku, WAREHOUSE));
            });
            server.createContext("/api/v1/inventory-reservations", ShopOrderCreationTests::reservation);
            server.start();
            return server;
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    private static void reservation(HttpExchange exchange) throws IOException {
        if ("GET".equals(exchange.getRequestMethod())) {
            String query = exchange.getRequestURI().getRawQuery();
            String tx = param(query, "externalTransactionId");
            if (!"Bearer reservations:read".equals(exchange.getRequestHeaders().getFirst("Authorization"))
                    || !tx.equals(param(query, "reservationRequestId"))) {
                reply(exchange, 403, "{}");
                return;
            }
            String row = ALLOCATIONS.getOrDefault(tx, "");
            reply(exchange, 200, "{\"items\":[" + row + "],\"page\":0,\"size\":2,\"hasNext\":false}");
            return;
        }
        var body = STUB_JSON.readTree(exchange.getRequestBody());
        String id = body.path("externalTransactionId").asString();
        if (!"Bearer reservations:write".equals(exchange.getRequestHeaders().getFirst("Authorization"))
                || !WAREHOUSE.equals(body.path("locationId").asString()) || !id.matches("SHOP-[A-F0-9-]{36}")
                || !id.equals(body.path("reservationRequestId").asString())
                || !id.equals(exchange.getRequestHeaders().getFirst("Idempotency-Key"))) {
            reply(exchange, 400, "{}");
            return;
        }
        boolean shortage = false;
        boolean lost = false;
        for (var line : body.path("items")) {
            String sku = line.path("skuId").asString();
            WRITES.computeIfAbsent(sku, ignored -> new AtomicInteger()).incrementAndGet();
            shortage |= "LOW".equals(sku);
            lost |= "LOST".equals(sku);
            if ("RACE".equals(sku)) {
                CLAIMED.countDown();
                try {
                    if (!ALLOW_FINISH.await(2, TimeUnit.SECONDS)) {
                        reply(exchange, 503, "{}");
                        return;
                    }
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    reply(exchange, 503, "{}");
                    return;
                }
            }
        }
        if (shortage) {
            reply(exchange, 409, "{\"code\":\"INSUFFICIENT_STOCK\"}");
            return;
        }
        String result = """
                {"reservationId":"RSV-%s","reservationRequestId":"%s","externalTransactionId":"%s",
                 "locationId":"%s","status":"ACTIVE","items":%s,"expiresAt":"%s"}
                """.formatted(UUID.randomUUID(), id, id, WAREHOUSE, body.path("items"), Instant.now().plusSeconds(600));
        ALLOCATIONS.putIfAbsent(id, result);
        reply(exchange, lost ? 503 : 201, lost ? "{}" : ALLOCATIONS.get(id));
    }

    private static String param(String query, String key) {
        for (String pair : query.split("&")) {
            if (pair.startsWith(key + "=")) {
                return URLDecoder.decode(pair.substring(key.length() + 1), StandardCharsets.UTF_8);
            }
        }
        return "";
    }

    private static void reply(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}