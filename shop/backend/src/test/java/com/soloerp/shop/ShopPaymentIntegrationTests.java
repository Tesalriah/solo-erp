package com.soloerp.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.soloerp.shop.payment.repository.ShopPaymentOutbox;
import com.soloerp.shop.payment.service.ShopPaymentDispatch;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "shop.payments.retry-enabled=false")
@Testcontainers
class ShopPaymentIntegrationTests {
    private static final ObjectMapper STUB_JSON = new ObjectMapper();
    private static final Map<String, String> ERP_MODE = new ConcurrentHashMap<>();
    private static final Map<String, String> ERP_SALES = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> ERP_WRITES = new ConcurrentHashMap<>();
    private static final HttpServer ERP = startErp();

    @Container
    static final MySQLContainer mysql = new MySQLContainer("mysql:8.4").withDatabaseName("shop_payments");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ShopPaymentDispatch dispatch;

    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        properties.add("spring.datasource.url", mysql::getJdbcUrl);
        properties.add("spring.datasource.username", mysql::getUsername);
        properties.add("spring.datasource.password", mysql::getPassword);
        properties.add("shop.auth.jwt-key", () -> Base64.getEncoder().encodeToString(bytes));
        properties.add("shop.erp.url", () -> "http://127.0.0.1:" + ERP.getAddress().getPort());
        properties.add("shop.erp.client-id", () -> "fixture-shop");
        properties.add("shop.erp.client-secret", () -> "fixture-secret");
    }

    @AfterAll
    static void stop() {
        ERP.stop(0);
    }

    // 고객 소유권과 결제 금액을 검증하고 같은 요청 두 건이 동시에 와도 결제·전송이 한 건인지 확인한다.
    @Test
    void concurrentIdenticalRequestsCaptureAndConfirmOnce() throws Exception {
        var order = order("normal", 600);
        var another = order("other", 600);
        var request = request("POST", order.path(), "{\"clientPaymentId\":\"FIRST\"}", order.token(), "unique");
        var inFlight = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        var concurrent = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        var first = inFlight.get();
        var second = concurrent.get();
        assertEquals(201, first.statusCode(), first.body());
        assertEquals(201, second.statusCode(), second.body());
        var payment = json.readTree(first.body());
        assertEquals(payment, json.readTree(second.body()));
        assertEquals("6000", payment.path("amount").asString());
        assertEquals("SUCCEEDED", payment.path("status").asString());
        assertEquals(payment, pay(order, "FIRST", "other-key", 201));
        assertEquals("IDEMPOTENCY_CONFLICT", pay(order, "CHANGED", "unique", 409).path("code").asString());
        assertEquals("STATE_CONFLICT", pay(order, "CHANGED", "fresh-key", 409).path("code").asString());
        assertEquals(payment, get(order, order.path() + "/" + payment.path("paymentId").asString(), 200));
        assertEquals(payment, get(order, order.path() + "?clientPaymentId=FIRST", 200).path("items").get(0));
        call("GET", order.path(), null, another.token(), null, 404);
        call("POST", order.path(), "{\"clientPaymentId\":\"FIRST\"}", another.token(), "unique", 404);
        assertEquals("CONFIRMED", state(order));
        assertEquals(1, paymentCount(order.id()));
        assertEquals(1, writes(order));
    }

    // ERP가 확정 뒤 응답을 잃으면 다음 전송에서 조회를 사용하고 원 결제를 다시 만들지 않는다.
    @Test
    void recoversLostConfirmationWithoutAnotherPost() throws Exception {
        var order = order("lost", 600);
        ERP_MODE.put(order.transaction(), "LOST");
        var payment = pay(order, "FIRST", "key", 201);
        String key = ShopPaymentOutbox.confirmationKey(order.id());
        assertDelay(key, 5);
        assertEquals("PENDING_PAYMENT", state(order));
        resume(key);
        assertEquals("CONFIRMED", state(order));
        assertEquals(payment, pay(order, "FIRST", "key", 201));
        assertEquals(1, paymentCount(order.id()));
        assertEquals(1, writes(order));
    }

    // ERP 일시 장애는 승인된 간격으로만 재전송하고, 권한 오류는 즉시 운영 확인 상태로 넘긴다.
    @Test
    void limitsTransientRetriesAndDoesNotRetryDeniedWrites() throws Exception {
        var order = order("retry", 600);
        ERP_MODE.put(order.transaction(), "UNAVAILABLE");
        pay(order, "FIRST", "key", 201);
        String key = ShopPaymentOutbox.confirmationKey(order.id());
        for (int delay : new int[]{5, 30, 120}) {
            assertDelay(key, delay);
            resume(key);
        }
        assertEquals("REQUIRES_REVIEW", eventState(key));
        assertEquals("PENDING_PAYMENT", state(order));
        assertEquals(4, writes(order));
        assertEquals(1, paymentCount(order.id()));

        var denied = order("denied", 600);
        ERP_MODE.put(denied.transaction(), "DENIED");
        pay(denied, "FIRST", "key", 201);
        assertEquals("REQUIRES_REVIEW", eventState(ShopPaymentOutbox.confirmationKey(denied.id())));
        assertEquals(1, writes(denied));
    }

    // 결제 시작 전에 만료를 알면 결제를 만들지 않고, ERP가 결제 후 만료를 확인하면 전액 보상한다.
    @Test
    void compensatesAnExpiredReservationExactlyOnce() throws Exception {
        var alreadyExpired = order("already-expired", -1);
        assertEquals("RESERVATION_EXPIRED", pay(alreadyExpired, "FIRST", "key", 409).path("code").asString());
        assertEquals(0, paymentCount(alreadyExpired.id()));

        var expired = order("compensate", 600);
        ERP_MODE.put(expired.transaction(), "EXPIRED");
        var paid = pay(expired, "FIRST", "key", 201);
        assertEquals("CANCELLED", state(expired));
        long payment = Long.parseLong(paid.path("paymentId").asString());
        assertEquals("6000", jdbc.sql("SELECT amount FROM refund WHERE full_refund_payment_id=:id")
                .param("id", payment).query(java.math.BigDecimal.class).single().toPlainString());
        assertEquals("SUCCEEDED", eventState(ShopPaymentOutbox.refundKey(payment)));
        assertEquals(paid, pay(expired, "FIRST", "key", 201));
        assertEquals(1, writes(expired));
        assertEquals(1, paymentCount(expired.id()));
    }

    // 기존 환불 결과가 아직 미확인이면 새 환불을 만들지 않고, 실패가 확인되면 같은 기록을 재처리한다.
    @Test
    void checksExistingRefundBeforeCancellingOrRetrying() throws Exception {
        var order = order("refund-retry", 600);
        ERP_MODE.put(order.transaction(), "UNAVAILABLE");
        var paid = pay(order, "FIRST", "key", 201);
        long payment = Long.parseLong(paid.path("paymentId").asString());
        String refundKey = ShopPaymentOutbox.refundKey(payment);
        jdbc.sql("""
                INSERT INTO refund(payment_id,refund_reference,full_refund_payment_id,purpose,amount,status,created_at)
                VALUES(:payment,:key,:payment,'RESERVATION_EXPIRED',6000,'PENDING',UTC_TIMESTAMP(6))
                """).param("payment", payment).param("key", refundKey).update();
        long refund = jdbc.sql("SELECT id FROM refund WHERE full_refund_payment_id=:id")
                .param("id", payment).query(Long.class).single();
        ERP_MODE.put(order.transaction(), "EXPIRED");
        resume(ShopPaymentOutbox.confirmationKey(order.id()));
        assertEquals("CANCEL_PENDING", state(order));
        assertDelay(refundKey, 5);
        resume(refundKey);
        assertEquals("CANCEL_PENDING", state(order));
        assertDelay(refundKey, 30);
        jdbc.sql("UPDATE refund SET status='FAILED' WHERE id=:id").param("id", refund).update();
        resume(refundKey);
        assertEquals("CANCELLED", state(order));
        assertEquals("SUCCEEDED", jdbc.sql("SELECT status FROM refund WHERE id=:id").param("id", refund).query(String.class).single());
        assertEquals(1, jdbc.sql("SELECT COUNT(*) FROM refund WHERE payment_id=:id").param("id", payment).query(Integer.class).single());
    }

    // 환불 응답이 끝까지 확인되지 않으면 잠정 취소를 유지하고 운영자 확인으로 넘긴다.
    @Test
    void keepsAnUnconfirmedRefundPendingForOperatorReview() throws Exception {
        var order = order("refund-review", 600);
        ERP_MODE.put(order.transaction(), "UNAVAILABLE");
        long payment = Long.parseLong(pay(order, "FIRST", "key", 201).path("paymentId").asString());
        String refundKey = ShopPaymentOutbox.refundKey(payment);
        jdbc.sql("""
                INSERT INTO refund(payment_id,refund_reference,full_refund_payment_id,purpose,amount,status,created_at)
                VALUES(:payment,:key,:payment,'RESERVATION_EXPIRED',6000,'PENDING',UTC_TIMESTAMP(6))
                """).param("payment", payment).param("key", refundKey).update();
        ERP_MODE.put(order.transaction(), "EXPIRED");
        resume(ShopPaymentOutbox.confirmationKey(order.id()));
        for (int delay : new int[]{5, 30, 120}) {
            assertDelay(refundKey, delay);
            resume(refundKey);
        }
        assertEquals("REQUIRES_REVIEW", eventState(refundKey));
        assertEquals("CANCEL_PENDING", state(order));
        assertEquals("PENDING", jdbc.sql("SELECT status FROM refund WHERE payment_id=:id")
                .param("id", payment).query(String.class).single());
    }

    private Fixture order(String label, int expirySeconds) throws Exception {
        String email = label + "@payments.example.test";
        var registered = call("POST", "/api/v1/members", json.writeValueAsString(Map.of(
                "email", email, "password", "payment-fixture-2026", "displayName", label)), null, null, 201);
        long member = Long.parseLong(registered.path("member").path("memberId").asString());
        String transaction = "PAYMENT-" + label;
        jdbc.sql("""
                INSERT INTO orders (member_id,external_transaction_id,erp_reservation_id,warehouse_code,
                                    reservation_expires_at,status,integration_status,created_at)
                VALUES (:member,:tx,:reservation,'PAY-WH',TIMESTAMPADD(SECOND,:expiry,UTC_TIMESTAMP(6)),
                        'PENDING_PAYMENT','SUCCEEDED',UTC_TIMESTAMP(6))
                """).param("member", member).param("tx", transaction).param("reservation", "RSV-" + label)
                .param("expiry", expirySeconds).update();
        long id = jdbc.sql("SELECT id FROM orders WHERE external_transaction_id=:tx").param("tx", transaction).query(Long.class).single();
        jdbc.sql("""
                INSERT INTO order_item (order_id,external_item_id,sku_code,product_name,quantity,unit_price,discount_amount,paid_amount)
                VALUES (:id,'LINE-1','SKU-M','검수 의류',2,3000,0,6000)
                """).param("id", id).update();
        return new Fixture(id, transaction, registered.path("accessToken").asString());
    }

    private void assertDelay(String key, int expected) {
        assertEquals("RETRY_PENDING", eventState(key));
        int remaining = jdbc.sql("""
                SELECT TIMESTAMPDIFF(SECOND,UTC_TIMESTAMP(6),next_attempt_at) FROM integration_outbox WHERE event_id=:key
                """).param("key", key).query(Integer.class).single();
        assertTrue(remaining >= expected - 3 && remaining <= expected, "재시도 대기: " + remaining);
    }

    private void resume(String key) {
        jdbc.sql("UPDATE integration_outbox SET next_attempt_at=UTC_TIMESTAMP(6) WHERE event_id=:key")
                .param("key", key).update();
        dispatch.sendDue();
    }

    private String state(Fixture order) throws Exception {
        return get(order, "/api/v1/orders/" + order.id(), 200).path("status").asString();
    }

    private String eventState(String key) {
        return jdbc.sql("SELECT status FROM integration_outbox WHERE event_id=:key").param("key", key).query(String.class).single();
    }

    private int paymentCount(long order) {
        return jdbc.sql("SELECT COUNT(*) FROM payment WHERE order_id=:id").param("id", order).query(Integer.class).single();
    }

    private static int writes(Fixture fixture) {
        return ERP_WRITES.get(fixture.transaction()).get();
    }

    private JsonNode pay(Fixture order, String client, String key, int status) throws Exception {
        return call("POST", order.path(), "{\"clientPaymentId\":\"" + client + "\"}", order.token(), key, status);
    }

    private JsonNode get(Fixture order, String path, int status) throws Exception {
        return call("GET", path, null, order.token(), null, status);
    }

    private JsonNode call(String method, String path, String body, String token, String key, int status) throws Exception {
        var response = http.send(request(method, path, body, token, key), HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), response.body());
        return response.body().isBlank() ? null : json.readTree(response.body());
    }

    private HttpRequest request(String method, String path, String body, String token, String key) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (key != null) request.header("Idempotency-Key", key);
        if (body == null) return request.method(method, HttpRequest.BodyPublishers.noBody()).build();
        return request.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private static HttpServer startErp() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/oauth2/token", exchange -> {
                String scope = param(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), "scope");
                reply(exchange, 200, """
                        {"access_token":"%s","token_type":"Bearer","expires_in":300,"scope":"%s"}
                        """.formatted(scope, scope));
            });
            server.createContext("/api/v1/sales", ShopPaymentIntegrationTests::sales);
            server.start();
            return server;
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    private static void sales(HttpExchange exchange) throws IOException {
        if ("GET".equals(exchange.getRequestMethod())) {
            if (!"Bearer sales:read".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                reply(exchange, 403, "{}");
                return;
            }
            String tx = param(exchange.getRequestURI().getRawQuery(), "externalTransactionId");
            reply(exchange, 200, "{\"items\":[" + ERP_SALES.getOrDefault(tx, "") + "],\"hasNext\":false}");
            return;
        }
        var body = STUB_JSON.readTree(exchange.getRequestBody());
        String tx = body.path("externalTransactionId").asString();
        if (!"Bearer sales:write".equals(exchange.getRequestHeaders().getFirst("Authorization"))
                || !"PAY-WH".equals(body.path("locationId").asString())
                || !body.path("paymentId").asString().startsWith("SHOP-PAY-")
                || !body.path("paidAt").isString() || exchange.getRequestHeaders().getFirst("Idempotency-Key") == null) {
            reply(exchange, 400, "{}");
            return;
        }
        ERP_WRITES.computeIfAbsent(tx, ignored -> new AtomicInteger()).incrementAndGet();
        String mode = ERP_MODE.getOrDefault(tx, "NORMAL");
        switch (mode) {
            case "EXPIRED" -> reply(exchange, 409, "{\"code\":\"RESERVATION_EXPIRED\"}");
            case "UNAVAILABLE" -> reply(exchange, 503, "{}");
            case "DENIED" -> reply(exchange, 403, "{}");
            default -> {
                String result = """
                        {"sourceSystem":"SHOP","externalTransactionId":"%s","reservationId":"%s",
                         "locationId":"PAY-WH","status":"CONFIRMED","confirmedAt":"%s","items":%s}
                        """.formatted(tx, body.path("reservationId").asString(), Instant.now(), body.path("items"));
                ERP_SALES.putIfAbsent(tx, result);
                reply(exchange, "LOST".equals(mode) ? 503 : 201, "LOST".equals(mode) ? "{}" : ERP_SALES.get(tx));
            }
        }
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

    private record Fixture(long id, String transaction, String token) {
        String path() {
            return "/api/v1/orders/" + id + "/payments";
        }
    }
}
