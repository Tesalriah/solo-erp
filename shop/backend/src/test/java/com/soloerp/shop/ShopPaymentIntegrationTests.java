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
import java.time.temporal.ChronoUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.soloerp.shop.order.service.ShopShipmentRefresh;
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
        properties = {"shop.payments.retry-enabled=false", "shop.shipments.sync-enabled=false"})
@Testcontainers
class ShopPaymentIntegrationTests {
    private static final ObjectMapper STUB_JSON = new ObjectMapper();
    private static final Map<String, String> ERP_MODE = new ConcurrentHashMap<>();
    private static final Map<String, String> ERP_SALES = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> ERP_WRITES = new ConcurrentHashMap<>();
    private static final Map<String, Integer> LOOKUP_ERRORS = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> LOOKUPS = new ConcurrentHashMap<>();
    private static final Map<String, LookupGate> LOOKUP_GATES = new ConcurrentHashMap<>();
    private static final Map<String, String> RELEASE_MODE = new ConcurrentHashMap<>();
    private static final Map<String, String> RELEASE_KEYS = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> RELEASE_CALLS = new ConcurrentHashMap<>();
    private static final Map<String, String> RETURN_RESULTS = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> RETURN_WRITES = new ConcurrentHashMap<>();
    private static final Map<String, String> RETURN_MODES = new ConcurrentHashMap<>();
    private static final Map<String, String> REFUND_RESULTS = new ConcurrentHashMap<>();
    private static final Map<String, String> PARTIAL_MODES = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> PARTIAL_WRITES = new ConcurrentHashMap<>();
    private static final AtomicInteger RETURN_IDS = new AtomicInteger();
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

    @Autowired
    ShopShipmentRefresh shipments;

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

    // 같은 미결제 주문의 동시 접수와 재전송은 예약 한 건만 해제하고 환불을 만들지 않는다.
    @Test
    void cancelsUnpaidOrderOnceAndChecksOwnershipAndReason() throws Exception {
        var order = order("unpaid-cancel", 600);
        var other = order("unpaid-other", 600);
        call("POST", order.cancellationPath(), "{}", null, "same", 401);
        call("POST", order.cancellationPath(), "{}", other.token(), "same", 404);
        cancel(order, "{\"extra\":1}", "same", 400);
        cancel(order, "{\"reason\":null}", "same", 400);
        var request = request("POST", order.cancellationPath(), "{\"reason\":\"고객 요청\"}", order.token(), "same");
        var first = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        var second = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, first.get().statusCode(), first.get().body());
        assertEquals(200, second.get().statusCode(), second.get().body());
        assertEquals("CANCELLED", state(order));
        assertEquals("CANCELLED", cancel(order, "{\"reason\":\"고객 요청\"}", "new-key", 200).path("status").asString());
        assertEquals("IDEMPOTENCY_CONFLICT", cancel(order, "{}", "same", 409).path("code").asString());
        long member = jdbc.sql("SELECT member_id FROM orders WHERE id=:order")
                .param("order", order.id()).query(Long.class).single();
        jdbc.sql("UPDATE orders SET member_id=:member WHERE id=:other")
                .param("member", member).param("other", other.id()).update();
        assertEquals("IDEMPOTENCY_CONFLICT", call("POST", other.cancellationPath(), "{\"reason\":\"고객 요청\"}",
                order.token(), "same", 409).path("code").asString());
        assertEquals("STATE_CONFLICT", pay(order, "FIRST", "pay", 409).path("code").asString());
        assertEquals(1, releases(order));
        assertEquals(0, paymentCount(order.id()));
        assertEquals(0, refundCount(order));
    }

    // 예약 해제 응답이 유실되면 취소를 대기로 유지하고 같은 ERP 키를 재사용한 뒤 전액 환불한다.
    @Test
    void paidCancellationRetriesLostReleaseAndRefundsOnce() throws Exception {
        var order = order("paid-cancel", 600);
        pay(order, "FIRST", "pay", 201);
        RELEASE_MODE.put(order.reservation(), "LOST");
        var pending = cancel(order, "{}", "cancel", 200);
        assertEquals("CANCEL_PENDING", pending.path("status").asString());
        assertEquals("RETRY_PENDING", pending.path("integrationStatus").asString());
        assertEquals(0, refundCount(order));
        var key = ShopPaymentOutbox.cancellationKey(order.id());
        assertEquals(key, RELEASE_KEYS.get(order.reservation()));
        assertDelay(key, 5);
        resume(key);
        assertEquals("CANCELLED", state(order));
        assertEquals("CANCELLED", cancel(order, "{}", "cancel", 200).path("status").asString());
        assertEquals(2, releases(order));
        assertEquals(1, refundCount(order));
        assertEquals("ORDER_CANCELLED", refundPurpose(order));
    }

    // 결제가 기록됐어도 ERP 확정 여부가 불명확하면 예약 해제를 실행하지 않는다.
    @Test
    void waitsForPaidConfirmationBeforeRelease() throws Exception {
        var order = order("cancel-waits", 600);
        ERP_MODE.put(order.transaction(), "LOST");
        pay(order, "FIRST", "pay", 201);
        assertEquals("CANCEL_PENDING", cancel(order, "{}", "cancel", 200).path("status").asString());
        dispatch.sendDue();
        assertEquals(0, releases(order));
        assertEquals(0, refundCount(order));
        resume(ShopPaymentOutbox.confirmationKey(order.id()));
        dispatch.sendDue();
        assertEquals("CANCELLED", state(order));
        assertEquals(1, releases(order));
        assertEquals(1, refundCount(order));
        assertEquals(1, writes(order));
    }

    // 재시도 중 예약 만료가 확정되면 만료 보상이 원 결제의 유일한 환불을 맡는다.
    @Test
    void expiryCompensationTakesPrecedenceOverCustomerCancellation() throws Exception {
        var order = order("cancel-expired", 600);
        ERP_MODE.put(order.transaction(), "UNAVAILABLE");
        pay(order, "FIRST", "pay", 201);
        assertEquals("CANCEL_PENDING", cancel(order, "{}", "cancel", 200).path("status").asString());
        ERP_MODE.put(order.transaction(), "EXPIRED");
        resume(ShopPaymentOutbox.confirmationKey(order.id()));
        dispatch.sendDue();
        assertEquals("CANCELLED", state(order));
        assertEquals(0, releases(order));
        assertEquals(1, refundCount(order));
        assertEquals("RESERVATION_EXPIRED", refundPurpose(order));
    }

    // 출고가 예약을 먼저 소비했다면 ERP 판매 시각을 동기화하고 환불을 거절한다.
    @Test
    void confirmedShipmentWinsAgainstCancellation() throws Exception {
        var order = order("cancel-shipped", 600);
        pay(order, "FIRST", "pay", 201);
        RELEASE_MODE.put(order.reservation(), "SHIPPED");
        var shipped = markShipped(order);
        assertEquals("STATE_CONFLICT", cancel(order, "{}", "cancel", 409).path("code").asString());
        assertEquals("STATE_CONFLICT", cancel(order, "{}", "cancel", 409).path("code").asString());
        var stored = get(order, "/api/v1/orders/" + order.id(), 200);
        assertEquals("SHIPPED", stored.path("status").asString());
        assertEquals(shipped, Instant.parse(stored.path("shippedAt").asString()));
        assertEquals(1, releases(order));
        assertEquals(0, refundCount(order));
    }

    // 업무 충돌이 출고로 확인되지 않으면 예약과 결제의 상태를 임의로 바꾸지 않는다.
    @Test
    void sendsUnverifiedReleaseOrConfirmationForReview() throws Exception {
        var order = order("release-review", 600);
        pay(order, "FIRST", "pay", 201);
        RELEASE_MODE.put(order.reservation(), "CONFLICT");
        var review = cancel(order, "{}", "cancel", 200);
        assertEquals("CANCEL_PENDING", review.path("status").asString());
        assertEquals("REQUIRES_REVIEW", review.path("integrationStatus").asString());
        assertEquals(0, refundCount(order));

        var denied = order("capture-review", 600);
        ERP_MODE.put(denied.transaction(), "DENIED");
        pay(denied, "FIRST", "pay", 201);
        assertEquals("REQUIRES_REVIEW", cancel(denied, "{}", "cancel", 200).path("integrationStatus").asString());
        assertEquals(0, releases(denied));
        assertEquals(0, refundCount(denied));
    }

    // 상세 새로고침은 소유권을 확인하고 확정된 출고를 저장한다. 목록 필터도 저장된 같은 상태를 반환한다.
    @Test
    void detailRefreshPublishesShipmentAndRespectsOwnership() throws Exception {
        var order = order("shipment-detail", 600);
        var outsider = order("shipment-outsider", 600);
        pay(order, "FIRST", "pay", 201);
        var shipped = markShipped(order);
        call("GET", order.orderPath(), null, outsider.token(), null, 404);
        assertEquals(0, lookups(order));
        assertEquals("SHIPPED", state(order));
        var listed = get(order, "/api/v1/orders?status=SHIPPED", 200);
        assertEquals(Long.toString(order.id()), listed.path("items").get(0).path("orderId").asString());
        assertEquals(shipped, Instant.parse(listed.path("items").get(0).path("shippedAt").asString()));
        assertEquals("SHIPPED", state(order));
        assertEquals(1, lookups(order));
    }

    // 고객 주문 ID 검색은 상태 필터보다 먼저 조회하고 ERP가 실패하면 마지막 확인 값을 유지한다.
    @Test
    void clientOrderFilterRefreshesAfterErpRecovery() throws Exception {
        var order = order("shipment-filter", 600);
        pay(order, "FIRST", "pay", 201);
        var shipped = markShipped(order);
        LOOKUP_ERRORS.put(order.transaction(), 503);
        var filtered = "/api/v1/orders?clientOrderId=" + order.transaction();
        var pending = get(order, filtered + "&status=CONFIRMED", 200).path("items").get(0);
        assertEquals("CONFIRMED", pending.path("status").asString());
        assertEquals("RETRY_PENDING", pending.path("integrationStatus").asString());
        assertTrue(pending.path("shippedAt").isNull());
        assertTrue(get(order, filtered + "&status=SHIPPED", 200).path("items").isEmpty());
        assertEquals(1, lookups(order));
        LOOKUP_ERRORS.remove(order.transaction());
        dueNow(order);
        var complete = get(order, filtered + "&status=SHIPPED", 200).path("items").get(0);
        assertEquals(shipped, Instant.parse(complete.path("shippedAt").asString()));
        assertEquals("SUCCEEDED", complete.path("integrationStatus").asString());
        assertEquals(2, lookups(order));
    }

    // 배경 작업은 식별자가 다른 ERP 결과를 저장하지 않고 후속 주문의 정상 출고는 반영한다.
    @Test
    void workerContinuesPastMismatchAndPersistsValidShipment() throws Exception {
        var bad = order("shipment-mismatch", 600);
        var good = order("shipment-worker", 600);
        pay(bad, "FIRST", "pay", 201);
        pay(good, "FIRST", "pay", 201);
        markShipped(bad);
        ERP_SALES.compute(bad.transaction(), (id, body) -> body.replace("\"locationId\":\"PAY-WH\"",
                "\"locationId\":\"OTHER-WH\""));
        var shipped = markShipped(good);
        shipments.refreshDue();
        assertEquals("CONFIRMED", storedState(bad));
        assertEquals("REQUIRES_REVIEW", get(bad, bad.orderPath(), 200).path("integrationStatus").asString());
        assertEquals("SHIPPED", storedState(good));
        var listed = get(good, "/api/v1/orders?status=SHIPPED&size=1", 200);
        assertEquals(shipped, Instant.parse(listed.path("items").get(0).path("shippedAt").asString()));
    }

    // 조회가 진행 중이어도 Shop DB에 잠금을 유지하지 않고 늦은 응답으로 취소 상태를 덮지 않는다.
    @Test
    void refreshDoesNotOverwriteCancellationDuringLookup() throws Exception {
        var order = order("shipment-cancel-race", 600);
        pay(order, "FIRST", "pay", 201);
        markShipped(order);
        var gate = new LookupGate(new CountDownLatch(1), new CountDownLatch(1));
        LOOKUP_GATES.put(order.transaction(), gate);
        var lookup = http.sendAsync(request("GET", order.orderPath(), null, order.token(), null),
                HttpResponse.BodyHandlers.ofString());
        try {
            assertTrue(gate.entered().await(4, TimeUnit.SECONDS));
            jdbc.sql("UPDATE orders SET status='CANCEL_PENDING' WHERE id=:id").param("id", order.id()).update();
        } finally {
            gate.release().countDown();
        }
        var response = lookup.get(6, TimeUnit.SECONDS);
        assertEquals(200, response.statusCode(), response.body());
        assertEquals("CANCEL_PENDING", json.readTree(response.body()).path("status").asString());
        assertEquals("CANCEL_PENDING", storedState(order));
    }

    // 주문 소유권과 7일 기한을 확인하며 중복 요청은 같은 ERP 반품으로 대조한다.
    @Test
    void validatesCustomerReturnWindowAndIdempotency() throws Exception {
        var pending = order("return-unshipped", 600);
        var shipped = order("return-main", 600);
        pay(shipped, "FIRST", "pay", 201);
        markShipped(shipped);
        String request = returnRequest("CUSTOMER-RETURN", "LINE-1", 1);
        call("POST", shipped.returnsPath(), request, null, "main", 401);
        call("POST", shipped.returnsPath(), request, pending.token(), "main", 404);
        assertEquals("STATE_CONFLICT", call("POST", pending.returnsPath(), request, pending.token(), "main", 409)
                .path("code").asString());
        assertEquals("QUANTITY_LIMIT_EXCEEDED", call("POST", shipped.returnsPath(),
                returnRequest("INVALID_QTY", "LINE-1", 3), shipped.token(), "qty", 409).path("code").asString());
        var initial = call("POST", shipped.returnsPath(), request, shipped.token(), "main", 201);
        assertEquals("REQUESTED", initial.path("status").asString());
        assertEquals(1, initial.path("items").get(0).path("requestedQuantity").asInt());
        assertEquals(initial, call("POST", shipped.returnsPath(), request, shipped.token(), "same-alias", 201));
        assertEquals("IDEMPOTENCY_CONFLICT", call("POST", shipped.returnsPath(),
                returnRequest("CUSTOMER-RETURN", "LINE-1", 2), shipped.token(), "main", 409).path("code").asString());
        String path = shipped.returnsPath() + "/" + initial.path("returnId").asString();
        call("GET", path, null, pending.token(), null, 404);
        jdbc.sql("UPDATE orders SET shipped_at=UTC_TIMESTAMP(6)-INTERVAL 8 DAY WHERE id=:id").param("id", shipped.id()).update();
        assertEquals(initial, call("POST", shipped.returnsPath(), request, shipped.token(), "main", 201));
        assertEquals("RETURN_WINDOW_EXPIRED", call("POST", shipped.returnsPath(),
                returnRequest("EXPIRED", "LINE-1", 1), shipped.token(), "expired", 409).path("code").asString());
        assertEquals(1, RETURN_WRITES.get(shipped.transaction()).get());
    }

    // ERP 쓰기 응답 유실 시 동일 반품을 찾고, 검수·완료 환불을 읽어도 이전 결과로 되돌리지 않는다.
    @Test
    void recoversReturnAndAppliesInspectionAndRefundOnce() throws Exception {
        var order = order("return-lost", 600);
        pay(order, "FIRST", "pay", 201);
        markShipped(order);
        RETURN_MODES.put(order.transaction(), "LOST");
        String request = returnRequest("RETURN-LOST", "LINE-1", 2);
        call("POST", order.returnsPath(), request, order.token(), "lost-key", 503);
        var initial = call("POST", order.returnsPath(), request, order.token(), "lost-key", 201);
        assertEquals(1, RETURN_WRITES.get(order.transaction()).get());
        String reference = queryReturnReference(order);
        var original = RETURN_RESULTS.get(reference);
        var pending = original.replace("\"status\":\"REQUESTED\"", "\"status\":\"REFUND_PENDING\"")
                .replace("\"normalQuantity\":0,\"defectiveQuantity\":0", "\"normalQuantity\":1,\"defectiveQuantity\":1");

        String erpId = STUB_JSON.readTree(original).path("returnId").asString();
        REFUND_RESULTS.put(erpId, """
                {"items":[{"refundId":"RF-1","returnId":"%s","items":[{"externalItemId":"LINE-1","amount":"6000"}]}],"hasNext":false}
                """.formatted(erpId));
        RETURN_RESULTS.put(reference, pending.replace("REFUND_PENDING", "REFUNDED"));
        var path = order.returnsPath() + "/" + initial.path("returnId").asString();
        var refunded = get(order, path, 200);
        assertEquals("REFUNDED", refunded.path("status").asString());
        assertEquals("6000", refunded.path("refundedAmount").asString());
        assertEquals(1, refunded.path("items").get(0).path("defectiveQuantity").asInt());
        assertEquals(0, refundCount(order));
        assertEquals("SUCCEEDED", refunded.path("refundStatus").asString());
        RETURN_RESULTS.put(reference, original);
        assertEquals(refunded, get(order, path, 200));
        assertEquals(refunded, get(order, order.returnsPath(), 200).path("items").get(0));
    }

    // ERP의 수량 한도 거절은 같은 요청에 재사용하며 새 ERP 반품을 발행하지 않는다.
    @Test
    void keepsErpQuantityRejectionForSameRequest() throws Exception {
        var order = order("return-cap", 600);
        pay(order, "FIRST", "pay", 201);
        markShipped(order);
        RETURN_MODES.put(order.transaction(), "LIMIT");
        String request = returnRequest("LIMITED", "LINE-1", 1);
        for (int attempt = 0; attempt < 2; attempt++) {
            assertEquals("QUANTITY_LIMIT_EXCEEDED", call("POST", order.returnsPath(), request, order.token(), "limit", 409)
                    .path("code").asString());
        }
        assertEquals(1, RETURN_WRITES.get(order.transaction()).get());
        assertEquals("REJECTED", get(order, order.returnsPath(), 200).path("items").get(0).path("status").asString());
    }

    // 원 단위 나머지는 누적 금액에 포함하고, ERP 응답을 잃어도 환불은 다시 만들지 않는다.
    @Test
    void partialRefundRoundingAndResponseRecoveryAreIdempotent() throws Exception {
        var order = order("partial-round", 600);
        jdbc.sql("UPDATE order_item SET quantity=3,paid_amount=10000 WHERE order_id=:id")
                .param("id", order.id()).update();
        pay(order, "FIRST", "pay", 201);
        markShipped(order);
        var first = preparePartial(order, "ROUND-FIRST", 1, 1, 0, null);
        dispatch.send(first.key());
        var firstResult = get(order, first.path(), 200);
        assertEquals("3333", firstResult.path("refundedAmount").asString());
        assertEquals("SUCCEEDED", firstResult.path("refundIntegrationStatus").asString());

        var second = preparePartial(order, "ROUND-SECOND", 2, 1, 1, "LOST");
        dispatch.send(second.key());
        assertDelay(second.key(), 5);
        assertEquals(2, refundCount(order));
        resume(second.key());
        var finalResult = get(order, second.path(), 200);
        assertEquals("REFUNDED", finalResult.path("status").asString());
        assertEquals("6667", finalResult.path("refundedAmount").asString());
        assertEquals("SUCCEEDED", finalResult.path("refundIntegrationStatus").asString());
        assertEquals(1, PARTIAL_WRITES.get(second.erpId()).get());
        var totals = jdbc.sql("""
                SELECT SUM(r.amount),COUNT(r.erp_refund_reference) FROM refund r JOIN payment p ON p.id=r.payment_id
                WHERE p.order_id=:id AND r.purpose='PARTIAL_RETURN'
                """).param("id", order.id()).query((row, index) -> row.getInt(1) + "/" + row.getInt(2)).single();
        assertEquals("10000/2", totals);
    }

    // ERP 장애가 계속돼도 Shop 환불 원장은 보존하며 제한된 재시도 뒤 운영 확인으로 표시한다.
    @Test
    void partialRefundRetriesWithoutRepeatingTheLocalRefund() throws Exception {
        var order = order("partial-denied", 600);
        pay(order, "FIRST", "pay", 201);
        markShipped(order);
        var refund = preparePartial(order, "RETRY", 1, 0, 1, "UNAVAILABLE");
        dispatch.send(refund.key());
        for (int delay : new int[]{5, 30, 120}) {
            assertDelay(refund.key(), delay);
            resume(refund.key());
        }
        assertEquals("REQUIRES_REVIEW", eventState(refund.key()));
        var result = get(order, refund.path(), 200);
        assertEquals("INSPECTED", result.path("status").asString());
        assertEquals("REQUIRES_REVIEW", result.path("refundIntegrationStatus").asString());
        assertEquals(4, PARTIAL_WRITES.get(refund.erpId()).get());
        assertEquals(1, refundCount(order));
        assertEquals(0, jdbc.sql("SELECT COUNT(*) FROM refund WHERE refund_reference=:ref AND erp_refund_reference IS NOT NULL")
                .param("ref", refund.key()).query(Integer.class).single());
    }

    private Partial preparePartial(Fixture order, String client, int quantity, int normal, int defective, String mode) throws Exception {
        var initial = call("POST", order.returnsPath(), returnRequest(client, "LINE-1", quantity),
                order.token(), client, 201);
        long id = Long.parseLong(initial.path("returnId").asString());
        var reference = jdbc.sql("SELECT return_reference FROM order_return WHERE id=:id").param("id", id).query(String.class).single();
        var original = RETURN_RESULTS.get(reference);
        var erpId = STUB_JSON.readTree(original).path("returnId").asString();
        RETURN_RESULTS.put(reference, original.replace("\"status\":\"REQUESTED\"", "\"status\":\"INSPECTED\"")
                .replace("\"normalQuantity\":0,\"defectiveQuantity\":0",
                        "\"normalQuantity\":" + normal + ",\"defectiveQuantity\":" + defective));
        if (mode != null) {
            PARTIAL_MODES.put(erpId, mode);
        }
        var path = order.returnsPath() + "/" + id;
        assertEquals("PENDING", get(order, path, 200).path("refundIntegrationStatus").asString());
        return new Partial(path, "shop-return-refund-" + id, erpId);
    }

    private record Partial(String path, String key, String erpId) {
    }

    private String queryReturnReference(Fixture order) {
        return jdbc.sql("SELECT return_reference FROM order_return WHERE order_id=:id")
                .param("id", order.id()).query(String.class).single();
    }

    private static String returnRequest(String id, String item, int quantity) {
        return """
                {"clientReturnId":"%s","items":[{"externalItemId":"%s","quantity":%d}]}
                """.formatted(id, item, quantity);
    }

    private String storedState(Fixture order) {
        return jdbc.sql("SELECT status FROM orders WHERE id=:id").param("id", order.id()).query(String.class).single();
    }

    private void dueNow(Fixture order) {
        jdbc.sql("UPDATE orders SET shipment_next_check_at=UTC_TIMESTAMP(6) WHERE id=:id")
                .param("id", order.id()).update();
    }

    private static Instant markShipped(Fixture order) {
        var shipped = Instant.now().truncatedTo(ChronoUnit.MICROS);
        ERP_SALES.compute(order.transaction(), (tx, existing) -> existing.replace("\"status\":\"CONFIRMED\"",
                "\"status\":\"SHIPPED\",\"shippedAt\":\"" + shipped + "\""));
        return shipped;
    }

    private static int lookups(Fixture order) {
        return LOOKUPS.getOrDefault(order.transaction(), new AtomicInteger()).get();
    }

    private JsonNode cancel(Fixture order, String body, String key, int status) throws Exception {
        return call("POST", order.cancellationPath(), body, order.token(), key, status);
    }

    private int refundCount(Fixture order) {
        return jdbc.sql("SELECT COUNT(*) FROM refund r JOIN payment p ON p.id=r.payment_id WHERE p.order_id=:order")
                .param("order", order.id()).query(Integer.class).single();
    }

    private String refundPurpose(Fixture order) {
        return jdbc.sql("SELECT r.purpose FROM refund r JOIN payment p ON p.id=r.payment_id WHERE p.order_id=:order")
                .param("order", order.id()).query(String.class).single();
    }

    private static int releases(Fixture order) {
        return RELEASE_CALLS.getOrDefault(order.reservation(), new AtomicInteger()).get();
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
            server.createContext("/api/v1/returns", ShopPaymentIntegrationTests::returns);
            server.createContext("/api/v1/inventory-reservations/", ShopPaymentIntegrationTests::reservation);
            server.start();
            return server;
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    // 예약 해제의 동일 키 재전송과 출고·일반 충돌을 ERP 계약과 같은 응답으로 재현한다.
    private static void reservation(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String id = path.substring(path.lastIndexOf('/') + 1);
        String mode = RELEASE_MODE.getOrDefault(id, "NORMAL");
        if ("GET".equals(exchange.getRequestMethod())) {
            if (!"Bearer reservations:read".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                reply(exchange, 403, "{}");
                return;
            }
            reply(exchange, 200, """
                    {"reservationId":"%s","externalTransactionId":"PAYMENT-%s","locationId":"PAY-WH","status":"%s"}
                    """.formatted(id, id.substring(4), "SHIPPED".equals(mode) ? "CONSUMED" : "CONFIRMED"));
            return;
        }
        String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        if (!"DELETE".equals(exchange.getRequestMethod())
                || !"Bearer reservations:write".equals(exchange.getRequestHeaders().getFirst("Authorization"))
                || key == null) {
            reply(exchange, 400, "{}");
            return;
        }
        var previous = RELEASE_KEYS.putIfAbsent(id, key);
        if (previous != null && !previous.equals(key)) {
            reply(exchange, 409, "{\"code\":\"IDEMPOTENCY_CONFLICT\"}");
            return;
        }
        int count = RELEASE_CALLS.computeIfAbsent(id, ignored -> new AtomicInteger()).incrementAndGet();
        if ("CONFLICT".equals(mode) || "SHIPPED".equals(mode)) {
            reply(exchange, 409, "{\"code\":\"STATE_CONFLICT\"}");
        } else if ("LOST".equals(mode) && count == 1) {
            reply(exchange, 503, "{}");
        } else {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        }
    }

    private static void sales(HttpExchange exchange) throws IOException {
        if ("GET".equals(exchange.getRequestMethod())) {
            if (!"Bearer sales:read".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                reply(exchange, 403, "{}");
                return;
            }
            String tx = param(exchange.getRequestURI().getRawQuery(), "externalTransactionId");
            LOOKUPS.computeIfAbsent(tx, ignored -> new AtomicInteger()).incrementAndGet();
            if (LOOKUP_ERRORS.containsKey(tx)) {
                reply(exchange, LOOKUP_ERRORS.get(tx), "{}");
                return;
            }
            var gate = LOOKUP_GATES.remove(tx);
            if (gate != null) {
                gate.entered().countDown();
                try {
                    if (!gate.release().await(3, TimeUnit.SECONDS)) {
                        reply(exchange, 504, "{}");
                        return;
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    reply(exchange, 504, "{}");
                    return;
                }
            }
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

    // ERP 반품 조회 응답과 완료 환불 페이지를 독립적으로 구성한다.
    private static void returns(HttpExchange exchange) throws IOException {
        String base = "/api/v1/returns";
        String path = exchange.getRequestURI().getPath();
        String scope = exchange.getRequestHeaders().getFirst("Authorization");
        if (path.endsWith("/refund-confirmations") && "POST".equals(exchange.getRequestMethod())) {
            confirmPartial(exchange, path.substring(base.length() + 1).split("/", 2)[0], scope);
            return;
        }
        if ("GET".equals(exchange.getRequestMethod()) && "Bearer returns:read".equals(scope)) {
            if (path.equals(base)) {
                String ref = param(exchange.getRequestURI().getRawQuery(), "externalReturnId");
                reply(exchange, 200, "{\"items\":[" + RETURN_RESULTS.getOrDefault(ref, "") + "],\"hasNext\":false}");
                return;
            }
            String reference = path.substring(base.length() + 1);
            if (reference.endsWith("/refund-confirmations")) {
                String id = reference.split("/", 2)[0];
                reply(exchange, 200, REFUND_RESULTS.getOrDefault(id, "{\"items\":[],\"hasNext\":false}"));
                return;
            }
            for (var result : RETURN_RESULTS.values()) {
                if (reference.equals(STUB_JSON.readTree(result).path("returnId").asString())) {
                    reply(exchange, 200, result);
                    return;
                }
            }
            reply(exchange, 404, "{}");
            return;
        }
        var body = STUB_JSON.readTree(exchange.getRequestBody());
        var ref = body.path("externalReturnId").asString();
        var tx = body.path("externalTransactionId").asString();
        if (!"Bearer returns:write".equals(scope) || !ref.equals(exchange.getRequestHeaders().getFirst("Idempotency-Key"))) {
            reply(exchange, 403, "{}");
            return;
        }
        int attempts = RETURN_WRITES.computeIfAbsent(tx, ignored -> new AtomicInteger()).incrementAndGet();
        String mode = RETURN_MODES.get(tx);
        if ("LIMIT".equals(mode)) {
            reply(exchange, 409, "{\"code\":\"QUANTITY_LIMIT_EXCEEDED\"}");
            return;
        }
        var items = STUB_JSON.createArrayNode();
        body.path("items").forEach(item -> items.add(STUB_JSON.createObjectNode()
                .put("externalItemId", item.path("externalItemId").asString()).put("requestedQuantity", item.path("quantity").asInt())
                .put("normalQuantity", 0).put("defectiveQuantity", 0)));
        String result = """
                {"returnId":"RET-%d","externalReturnId":"%s","externalTransactionId":"%s","sourceSystem":"SHOP",
                 "locationId":"PAY-WH","status":"REQUESTED","requestedAt":"%s","items":%s}
                """.formatted(RETURN_IDS.incrementAndGet(), ref, tx, body.path("requestedAt").asString(), items);
        RETURN_RESULTS.putIfAbsent(ref, result);
        boolean lost = "LOST".equals(mode) && attempts == 1;
        reply(exchange, lost ? 503 : 201, lost ? "{}" : RETURN_RESULTS.get(ref));
    }

    // 처리한 뒤 응답이 사라지는 ERP 환불을 재현한다.
    private static void confirmPartial(HttpExchange exchange, String id, String scope) throws IOException {
        var body = STUB_JSON.readTree(exchange.getRequestBody());
        if (!"Bearer returns:write".equals(scope) || !body.path("externalRefundId").asString()
                .equals(exchange.getRequestHeaders().getFirst("Idempotency-Key"))) {
            reply(exchange, 403, "{}");
            return;
        }
        int attempt = PARTIAL_WRITES.computeIfAbsent(id, ignored -> new AtomicInteger()).incrementAndGet();
        var mode = PARTIAL_MODES.get(id);
        if ("UNAVAILABLE".equals(mode)) {
            reply(exchange, 503, "{}");
            return;
        }
        String result = """
                {"refundId":"RF-%s","returnId":"%s","externalRefundId":"%s","completedAt":"%s","items":%s}
                """.formatted(id, id, body.path("externalRefundId").asString(), body.path("completedAt").asString(), body.path("items"));
        REFUND_RESULTS.put(id, "{\"items\":[" + result + "],\"hasNext\":false}");
        RETURN_RESULTS.replaceAll((ref, current) -> current.contains("\"returnId\":\"" + id + "\"")
                ? current.replace("\"status\":\"INSPECTED\"", "\"status\":\"REFUNDED\"") : current);
        boolean lost = "LOST".equals(mode) && attempt == 1;
        reply(exchange, lost ? 503 : 201, lost ? "{}" : result);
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

    private record LookupGate(CountDownLatch entered, CountDownLatch release) {
    }

    private record Fixture(long id, String transaction, String token) {
        String orderPath() {
            return "/api/v1/orders/" + id;
        }

        String returnsPath() {
            return orderPath() + "/returns";
        }

        String cancellationPath() {
            return "/api/v1/orders/" + id + "/cancellations";
        }

        String reservation() {
            return "RSV-" + transaction.substring("PAYMENT-".length());
        }

        String path() {
            return "/api/v1/orders/" + id + "/payments";
        }
    }
}
