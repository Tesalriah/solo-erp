package com.soloerp.pos.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.soloerp.pos.integration.ErpStaffClient.Access;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ErpStaffClientTest {
    private static final String STAFF = "EMP-1";
    private static final String STORE = "STORE-1";

    private final AtomicInteger tokens = new AtomicInteger();
    private final AtomicInteger queries = new AtomicInteger();
    private final AtomicInteger tokenStatus = new AtomicInteger(200);
    private final AtomicInteger queryStatus = new AtomicInteger(200);
    private final AtomicInteger ttl = new AtomicInteger(300);
    private HttpServer erp;
    private ErpStaffClient pos;
    private volatile boolean rejectFirstToken;

    @BeforeEach
    void start() throws IOException {
        erp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        erp.createContext("/oauth2/token", this::issue);
        erp.createContext("/api/v1/employees/" + STAFF + "/pos-access", this::lookup);
        erp.start();
        pos = new ErpStaffClient(new ErpClient("http://127.0.0.1:" + erp.getAddress().getPort(), "pos-test", "fixture-only"));
    }

    @AfterEach
    void stop() {
        erp.stop(0);
    }

    // 동시에 조회해도 토큰만 공유하며, 퇴사 응답은 새 호출에서 바로 반영한다.
    @Test
    void reusesOnlyTokensAcrossConcurrentMembershipLookups() throws Exception {
        try (var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = calls.submit(() -> pos.lookup(STAFF, STORE));
            var second = calls.submit(() -> pos.lookup(STAFF, STORE));
            assertEquals(List.of(Access.ALLOWED, Access.ALLOWED), List.of(first.get(), second.get()));
        }
        assertEquals(1, tokens.get());
        assertEquals(2, queries.get());
        queryStatus.set(403);
        assertEquals(Access.DENIED, pos.lookup(STAFF, STORE));
        assertEquals(1, tokens.get());
        assertEquals(3, queries.get());
    }

    // ERP가 이전 토큰을 거절하면 한 번만 갱신하고 소속을 다시 확인한다.
    @Test
    void renewsTokenOnceWhenErpRejectsIt() {
        rejectFirstToken = true;
        assertEquals(Access.ALLOWED, pos.lookup(STAFF, STORE));
        assertEquals(2, tokens.get());
        assertEquals(2, queries.get());
    }

    // ERP 장애와 권한 거절은 POS 호출자에게 서로 다른 결과로 전달한다.
    @Test
    void distinguishesOutagesFromDeniedMembership() {
        tokenStatus.set(503);
        assertEquals(Access.UNAVAILABLE, pos.lookup(STAFF, STORE));
        tokenStatus.set(200);
        queryStatus.set(503);
        assertEquals(Access.UNAVAILABLE, pos.lookup(STAFF, STORE));
        queryStatus.set(404);
        assertEquals(Access.DENIED, pos.lookup(STAFF, STORE));
    }

    // 곧 만료될 토큰은 다음 직원 조회 전에 갱신한다.
    @Test
    void renewsNearExpiryTokens() {
        ttl.set(1);
        assertEquals(Access.ALLOWED, pos.lookup(STAFF, STORE));
        assertEquals(Access.ALLOWED, pos.lookup(STAFF, STORE));
        assertEquals(2, tokens.get());
    }

    private void issue(HttpExchange exchange) throws IOException {
        int id = tokens.incrementAndGet();
        String key = Base64.getEncoder().encodeToString("pos-test:fixture-only".getBytes(StandardCharsets.UTF_8));
        String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        if (!("Basic " + key).equals(exchange.getRequestHeaders().getFirst("Authorization"))
                || !form.contains("grant_type=client_credentials") || !form.contains("scope=pos-staff%3Aread")) {
            respond(exchange, 400, "{}");
            return;
        }
        respond(exchange, tokenStatus.get(), """
                {"access_token":"fixture-%d","token_type":"Bearer","expires_in":%d,"scope":"pos-staff:read"}
                """.formatted(id, ttl.get()));
    }

    private void lookup(HttpExchange exchange) throws IOException {
        queries.incrementAndGet();
        String bearer = exchange.getRequestHeaders().getFirst("Authorization");
        if (!("locationId=" + STORE).equals(exchange.getRequestURI().getQuery()) || bearer == null
                || !bearer.startsWith("Bearer fixture-")) {
            respond(exchange, 400, "{}");
            return;
        }
        int status = rejectFirstToken && "Bearer fixture-1".equals(bearer) ? 401 : queryStatus.get();
        respond(exchange, status, """
                {"employeeCode":"EMP-1","employmentStatus":"ACTIVE","locationId":"STORE-1"}
                """);
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        try (exchange) {
            byte[] content = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, content.length);
            exchange.getResponseBody().write(content);
        }
    }
}
