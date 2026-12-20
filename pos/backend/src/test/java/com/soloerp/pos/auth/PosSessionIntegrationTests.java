package com.soloerp.pos.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.soloerp.pos.sales.service.PosSaleDispatch;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@Import(PosSessionIntegrationTests.StoreProbe.class)
class PosSessionIntegrationTests {
    private static final String COOKIE = "SOLOERP_POS_SESSION";
    private static final String LOGIN_ID = "pos-fixture";
    private static final String PASSWORD = UUID.randomUUID() + "비".repeat(92);
    private static final String CSRF = "/api/v1/auth/csrf";
    private static final String SALES = "/api/v1/sales";
    private static final String SESSIONS = "/api/v1/auth/sessions";
    private static final String SESSION = "/api/v1/auth/session";
    private static final String PRODUCTS = "/api/v1/products";
    private static final String STOCK = "/api/v1/inventories/";
    private static final AtomicInteger CATALOG_STATUS = new AtomicInteger(200);
    private static final AtomicInteger STOCK_STATUS = new AtomicInteger(200);
    private static final AtomicInteger RESERVATION_STATUS = new AtomicInteger(201);
    private static final AtomicInteger RESERVATION_CALLS = new AtomicInteger();
    private static final ConcurrentHashMap<String, String> ERP_RESERVATIONS = new ConcurrentHashMap<>();
    private static final AtomicInteger RELEASE_STATUS = new AtomicInteger(204);
    private static final AtomicInteger RELEASE_CALLS = new AtomicInteger();
    private static final ConcurrentHashMap<String, String> RELEASED_RESERVATIONS = new ConcurrentHashMap<>();
    private static volatile boolean loseReleaseResponse;
    private static final AtomicInteger RETURN_POSTS = new AtomicInteger();
    private static final ConcurrentHashMap<String, tools.jackson.databind.JsonNode> ERP_RETURNS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, String> ERP_REFUNDS = new ConcurrentHashMap<>();
    private static final AtomicInteger REFUND_POSTS = new AtomicInteger();
    private static volatile boolean loseRefundResponse;
    private static volatile String returnPhase;
    private static volatile String confirmationAt;
    private static volatile boolean loseReturnResponse;
    private static final AtomicInteger SALE_POSTS = new AtomicInteger();
    private static final AtomicInteger SALE_LOOKUPS = new AtomicInteger();
    private static final AtomicInteger SALE_STATUS = new AtomicInteger(201);
    private static final ConcurrentHashMap<String, String> ERP_SALES = new ConcurrentHashMap<>();
    private static volatile boolean loseSaleResponse;
    private static final AtomicInteger PRODUCT_CALLS = new AtomicInteger();
    private static final AtomicInteger STOCK_CALLS = new AtomicInteger();
    private static volatile String stockLocation = "STORE-SEOUL";
    private static final String STORE_WORK = "/api/v1/test/store-work";
    private static final AtomicInteger LOOKUP_STATUS = new AtomicInteger(200);
    private static final AtomicInteger LOOKUPS = new AtomicInteger();
    private static final AtomicInteger EXECUTIONS = new AtomicInteger();
    private static final HttpServer ERP = startErp();

    @Container
    static final MySQLContainer mysql = new MySQLContainer("mysql:8.4").withDatabaseName("pos_auth_test");

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ObjectMapper json;

    @Autowired
    PosSaleDispatch dispatch;

    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    private final HttpClient browser = HttpClient.newBuilder().cookieHandler(cookies).build();

    // Flyway를 실행한 격리 MySQL과 실제 TCP 연결을 사용하는 ERP 모의 서버를 연결한다.
    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", mysql::getJdbcUrl);
        properties.add("spring.datasource.username", mysql::getUsername);
        properties.add("spring.datasource.password", mysql::getPassword);
        properties.add("pos.erp.url", () -> "http://127.0.0.1:" + ERP.getAddress().getPort());
        properties.add("pos.sales.retry-enabled", () -> false);
        properties.add("pos.erp.client-id", () -> "pos-fixture");
        properties.add("pos.erp.client-secret", () -> "fixture-only");
        properties.add("server.servlet.session.cookie.secure", () -> false);
    }

    @BeforeAll
    static void createStaff(@Autowired JdbcClient jdbc, @Autowired PasswordEncoder passwords) {
        jdbc.sql("""
                INSERT INTO store (id, code, name, erp_location_code) VALUES
                    (10, 'SEOUL', '서울점', 'STORE-SEOUL'), (20, 'BUSAN', '부산점', 'STORE-BUSAN')
                """).update();
        jdbc.sql("INSERT INTO employee (id, erp_employee_code, store_id) VALUES (30, 'EMP-30', 10)").update();
        jdbc.sql("""
                INSERT INTO user_account (id, employee_id, login_id, password_hash) VALUES (40, 30, :login, :hash)
                """).param("login", LOGIN_ID).param("hash", passwords.encode(PASSWORD)).update();
        seedSales(jdbc);
    }

    private static void seedSales(JdbcClient jdbc) {
        jdbc.sql("""
                INSERT INTO employee (id, erp_employee_code, store_id, active)
                VALUES (31, 'EMP-31', 20, FALSE)
                """).update();
        jdbc.sql("""
                INSERT INTO terminal (id, store_id, code) VALUES (50, 10, 'SEOUL-01'), (51, 20, 'BUSAN-01')
                """).update();
        jdbc.sql("""
                INSERT INTO sales (id, store_id, employee_id, terminal_id, external_transaction_id,
                    status, integration_status, created_at, completed_at)
                VALUES
                    (60, 10, 31, 50, 'OLD-SEOUL', 'COMPLETED', 'SUCCEEDED', '2026-12-01 00:00:00', '2026-12-01 00:00:10'),
                    (61, 10, 30, 50, 'NEW-SEOUL', 'PENDING_PAYMENT', 'PENDING', '2026-12-01 01:00:00', NULL),
                    (62, 20, 31, 51, 'NEW-BUSAN', 'COMPLETED', 'SUCCEEDED', '2026-12-01 01:00:00', '2026-12-01 01:00:10')
                """).update();
        jdbc.sql("""
                INSERT INTO sales_item (sales_id, external_item_id, sku_code, product_name, quantity,
                    unit_price, discount_amount, paid_amount)
                VALUES (60, 'ITEM-60', 'TS-NM', '판매 당시 티셔츠', 2, 12000, 2000, 22000),
                    (61, 'ITEM-61', 'TS-NM', '티셔츠', 1, 12000, 0, 12000),
                    (62, 'ITEM-62', 'TS-NM', '다른 매장 티셔츠', 1, 15000, 0, 15000)
                """).update();
    }

    @BeforeEach
    void reset() {
        jdbc.sql("UPDATE employee SET store_id = 10 WHERE id = 30").update();
        jdbc.sql("UPDATE user_account SET active = TRUE WHERE id = 40").update();
        LOOKUP_STATUS.set(200);
        LOOKUPS.set(0);
        EXECUTIONS.set(0);
        CATALOG_STATUS.set(200);
        STOCK_STATUS.set(200);
        PRODUCT_CALLS.set(0);
        STOCK_CALLS.set(0);
        stockLocation = "STORE-SEOUL";
        RESERVATION_STATUS.set(201);
        RESERVATION_CALLS.set(0);
        ERP_RESERVATIONS.clear();
        RELEASED_RESERVATIONS.clear();
        RELEASE_STATUS.set(204);
        RELEASE_CALLS.set(0);
        loseReleaseResponse = false;
        RETURN_POSTS.set(0);
        ERP_RETURNS.clear();
        ERP_REFUNDS.clear();
        REFUND_POSTS.set(0);
        loseRefundResponse = false;
        returnPhase = "REQUESTED";
        confirmationAt = "2026-12-01T08:00:00Z";
        loseReturnResponse = false;
        SALE_POSTS.set(0);
        SALE_LOOKUPS.set(0);
        SALE_STATUS.set(201);
        ERP_SALES.clear();
        loseSaleResponse = false;
    }

    // 새 판매만 제거해 각 테스트가 같은 기준 판매 데이터로 시작하게 한다.
    @AfterEach
    void cleanCreatedSales() {
        jdbc.sql("""
                DELETE i FROM refund_item i JOIN refund r ON r.id=i.refund_id
                JOIN payment p ON p.id=r.payment_id JOIN sales s ON s.id=p.sales_id
                WHERE s.external_transaction_id LIKE 'CREATE-%'
                """).update();
        jdbc.sql("""
                DELETE r FROM refund r JOIN payment p ON p.id=r.payment_id JOIN sales s ON s.id=p.sales_id
                WHERE s.external_transaction_id LIKE 'CREATE-%'
                """).update();
        jdbc.sql("""
                DELETE k FROM sale_return_request_key k JOIN sales_return r ON r.id=k.return_id JOIN sales s ON s.id=r.sales_id
                WHERE s.external_transaction_id LIKE 'CREATE-%'
                """).update();
        jdbc.sql("""
                DELETE i FROM sales_return_item i JOIN sales_return r ON r.id=i.sales_return_id JOIN sales s ON s.id=r.sales_id
                WHERE s.external_transaction_id LIKE 'CREATE-%'
                """).update();
        jdbc.sql("""
                DELETE r FROM sales_return r JOIN sales s ON s.id=r.sales_id WHERE s.external_transaction_id LIKE 'CREATE-%'
                """).update();
        jdbc.sql("""
                DELETE r FROM sale_cancellation_request r JOIN sales s ON s.id=r.sale_id
                WHERE s.external_transaction_id LIKE 'CREATE-%'
                """).update();
        jdbc.sql("DELETE FROM integration_outbox WHERE external_transaction_id LIKE 'CREATE-%'").update();
        jdbc.sql("""
                DELETE k FROM payment_request_key k JOIN payment p ON p.id=k.payment_id JOIN sales s ON s.id=p.sales_id
                WHERE s.external_transaction_id LIKE 'CREATE-%'
                """).update();
        jdbc.sql("DELETE p FROM payment p JOIN sales s ON s.id=p.sales_id WHERE s.external_transaction_id LIKE 'CREATE-%'")
                .update();
        jdbc.sql("DELETE k FROM sale_creation_key k JOIN sales s ON s.id=k.sale_id WHERE s.external_transaction_id LIKE 'CREATE-%'")
                .update();
        jdbc.sql("DELETE i FROM sales_item i JOIN sales s ON s.id=i.sales_id WHERE s.external_transaction_id LIKE 'CREATE-%'")
                .update();
        jdbc.sql("DELETE FROM sales WHERE external_transaction_id LIKE 'CREATE-%'").update();
    }

    @AfterAll
    static void stopErp() {
        ERP.stop(0);
    }

    // 쿠키 범위와 CSRF 교체를 확인하고, ERP 장애가 발생해도 안전하게 로그아웃한다.
    @Test
    void rotatesSessionAndCsrfThenLogsOutDuringErpOutage() throws Exception {
        var csrf = send("GET", CSRF, null, null);
        assertEquals(200, csrf.statusCode(), csrf.body());
        var setCookie = csrf.headers().firstValue("Set-Cookie").orElseThrow();
        assertTrue(setCookie.startsWith(COOKIE + "="), setCookie);
        assertTrue(setCookie.contains("HttpOnly"), setCookie);
        assertTrue(setCookie.contains("SameSite=Lax"), setCookie);
        assertFalse(setCookie.contains("Domain="), setCookie);
        var before = sessionCookie();
        var oldToken = token(csrf);
        assertTrue(oldToken.matches("[A-Za-z0-9_-]{1,64}"), oldToken);

        var login = login(oldToken);
        assertEquals(200, login.statusCode(), login.body());
        assertNotEquals(before, sessionCookie());
        assertEquals(json.readTree("""
                {"employeeId":"30","displayName":"pos-fixture","storeId":"10","locationId":"STORE-SEOUL"}
                """), json.readTree(login.body()));
        assertEquals(200, send("GET", SESSION, null, null).statusCode());
        assertEquals(2, LOOKUPS.get());

        assertError(403, "CSRF_INVALID", send("DELETE", SESSION, oldToken, null));
        var freshToken = token(send("GET", CSRF, null, null));
        LOOKUP_STATUS.set(503);
        assertEquals(204, send("DELETE", SESSION, freshToken, null).statusCode());
        assertEquals(2, LOOKUPS.get());
        assertError(401, "UNAUTHENTICATED", send("GET", SESSION, null, null));
    }

    // 잘못된 자격증명, CSRF 누락, 다른 매장 지정을 ERP 호출 전에 거절한다.
    @Test
    void rejectsInvalidCredentialsCsrfAndInjectedStore() throws Exception {
        var goodToken = token(send("GET", CSRF, null, null));
        assertError(403, "CSRF_INVALID", login(null));
        assertError(401, "UNAUTHENTICATED", send("POST", SESSIONS, goodToken,
                "{\"loginId\":\"pos-fixture\",\"password\":\"wrong\"}"));
        assertError(400, "VALIDATION_FAILED", send("POST", SESSIONS, goodToken,
                "{\"loginId\":\"pos-fixture\",\"password\":\"wrong\",\"storeId\":\"20\"}"));
        assertError(400, "VALIDATION_FAILED", send("POST", SESSIONS, goodToken,
                "{\"loginId\":\"pos-fixture\",\"password\":1234}"));
        assertEquals(0, LOOKUPS.get());
        assertError(401, "UNAUTHENTICATED", send("GET", SESSION, null, null));
    }

    // ERP가 소속을 확인하지 못하면 로그인 세션이 생기지 않는다.
    @Test
    void doesNotEstablishSessionUntilErpConfirmsMembership() throws Exception {
        var csrf = token(send("GET", CSRF, null, null));
        LOOKUP_STATUS.set(403);
        assertError(403, "FORBIDDEN", login(csrf));
        LOOKUP_STATUS.set(503);
        assertError(503, "ERP_UNAVAILABLE", login(csrf));
        assertError(401, "UNAUTHENTICATED", send("GET", SESSION, null, null));
        LOOKUP_STATUS.set(200);
        assertEquals(200, login(csrf).statusCode());
    }

    // 로그인 직후의 권한을 재사용하지 않고 매장 요청마다 ERP에 소속을 조회한다.
    @Test
    void blocksStoreWorkImmediatelyOnRevocationOrOutage() throws Exception {
        assertEquals(200, login(token(send("GET", CSRF, null, null))).statusCode());
        assertEquals(200, send("GET", STORE_WORK, null, null).statusCode());
        LOOKUP_STATUS.set(404);
        assertError(403, "FORBIDDEN", send("GET", STORE_WORK, null, null));
        LOOKUP_STATUS.set(503);
        assertError(503, "ERP_UNAVAILABLE", send("GET", STORE_WORK, null, null));
        assertEquals(1, EXECUTIONS.get());
        LOOKUP_STATUS.set(200);
        assertEquals(200, send("GET", STORE_WORK, null, null).statusCode());
        assertEquals(5, LOOKUPS.get());
        assertEquals(2, EXECUTIONS.get());
    }

    // POS 매장 재배정과 계정 비활성화는 기존 세션에서 즉시 반영한다.
    @Test
    void blocksSessionsBoundToAnOldStoreOrInactiveAccount() throws Exception {
        assertEquals(200, login(token(send("GET", CSRF, null, null))).statusCode());
        jdbc.sql("UPDATE employee SET store_id = 20 WHERE id = 30").update();
        assertError(403, "FORBIDDEN", send("GET", SESSION, null, null));
        jdbc.sql("UPDATE employee SET store_id = 10 WHERE id = 30").update();
        jdbc.sql("UPDATE user_account SET active = FALSE WHERE id = 40").update();
        assertError(403, "FORBIDDEN", send("GET", STORE_WORK, null, null));
        assertEquals(1, LOOKUPS.get());
        assertEquals(0, EXECUTIONS.get());
    }

    // 상품을 검색할 때 고객 입력의 +와 &를 인코딩하고 매장 직원 권한을 먼저 확인한다.
    @Test
    void searchesWithTheCatalogScopeAndValidatesThePage() throws Exception {
        assertError(401, "UNAUTHENTICATED", send("GET", PRODUCTS, null, null));
        assertEquals(200, login(token(send("GET", CSRF, null, null))).statusCode());
        assertError(400, "VALIDATION_FAILED", send("GET", PRODUCTS + "?size=0", null, null));
        assertEquals(0, PRODUCT_CALLS.get());

        var result = send("GET", PRODUCTS + "?q=A%2BB%26C&barcode=0070&page=1&size=5", null, null);
        assertEquals(200, result.statusCode(), result.body());
        var page = json.readTree(result.body());
        assertEquals(1, page.path("page").asInt());
        assertEquals("TS-NM", page.path("items").get(0).path("skus").get(0).path("skuId").asString());
        assertEquals(1, PRODUCT_CALLS.get());

        CATALOG_STATUS.set(503);
        assertError(503, "ERP_UNAVAILABLE", send("GET", PRODUCTS, null, null));
        LOOKUP_STATUS.set(403);
        assertError(403, "FORBIDDEN", send("GET", PRODUCTS, null, null));
        assertEquals(2, PRODUCT_CALLS.get());
    }

    // 요청에 다른 매장을 넣어도 세션 매장만 사용한다. ERP 응답의 매장도 대조한다.
    @Test
    void readsOnlyTheSessionStoreInventory() throws Exception {
        assertEquals(200, login(token(send("GET", CSRF, null, null))).statusCode());
        var result = send("GET", STOCK + "TS-NM?locationId=STORE-BUSAN", null, null);
        assertEquals(200, result.statusCode(), result.body());
        var stock = json.readTree(result.body());
        assertEquals("STORE-SEOUL", stock.path("locationId").asString());
        assertEquals(4, stock.path("availableQuantity").asInt());
        assertTrue(stock.path("reservationAvailable").asBoolean());

        stockLocation = "STORE-BUSAN";
        assertError(503, "ERP_UNAVAILABLE", send("GET", STOCK + "TS-NM", null, null));
        assertEquals(2, STOCK_CALLS.get());
    }

    // 등록된 재고가 없으면 404로, ERP 장애나 소속 조회 실패는 503으로 처리한다.
    @Test
    void distinguishesAnUnknownStockRowFromErpOutages() throws Exception {
        assertEquals(200, login(token(send("GET", CSRF, null, null))).statusCode());
        assertError(404, "NOT_FOUND", send("GET", STOCK + "TS.NM", null, null));
        assertError(404, "NOT_FOUND", send("GET", STOCK + "UNREGISTERED", null, null));
        STOCK_STATUS.set(503);
        assertError(503, "ERP_UNAVAILABLE", send("GET", STOCK + "TS-NM", null, null));
        LOOKUP_STATUS.set(503);
        assertError(503, "ERP_UNAVAILABLE", send("GET", STOCK + "TS-NM", null, null));
        assertEquals(2, STOCK_CALLS.get());
    }

    // 세션 매장의 판매만 최신순으로 보여주며, 상태 필터와 UTC로 변환한 기간 경계를 검증한다.
    @Test
    void listsOnlyCurrentStoreSalesWithStablePaginationAndFilters() throws Exception {
        assertError(401, "UNAUTHENTICATED", send("GET", SALES, null, null));
        assertEquals(200, login(token(send("GET", CSRF, null, null))).statusCode());
        var first = send("GET", SALES + "?size=1&storeId=20", null, null);
        assertEquals(200, first.statusCode(), first.body());
        var page = json.readTree(first.body());
        assertTrue(page.path("hasNext").asBoolean());
        assertEquals("NEW-SEOUL", page.path("items").get(0).path("clientSaleId").asString());

        var second = send("GET", SALES + "?size=1&page=1", null, null);
        assertEquals(200, second.statusCode(), second.body());
        var next = json.readTree(second.body());
        assertFalse(next.path("hasNext").asBoolean());
        assertEquals("OLD-SEOUL", next.path("items").get(0).path("clientSaleId").asString());

        var filtered = send("GET", SALES + "?status=COMPLETED&from=2026-12-01T09:00:00%2B09:00"
                + "&to=2026-12-01T00:00:00Z&clientSaleId=OLD-SEOUL", null, null);
        assertEquals(200, filtered.statusCode(), filtered.body());
        assertEquals(1, json.readTree(filtered.body()).path("items").size());
        // 타 매장에만 일치하는 연동 상태가 있어도 검색 결과에 포함되지 않는다.
        jdbc.sql("UPDATE sales SET integration_status=\'REQUIRES_REVIEW\' WHERE external_transaction_id=\'NEW-BUSAN\'").update();
        var denied = send("GET", SALES + "?clientSaleId=NEW-BUSAN&integrationStatus=REQUIRES_REVIEW", null, null);
        assertEquals(200, denied.statusCode(), denied.body());
        assertEquals(0, json.readTree(denied.body()).path("items").size());

        assertError(400, "VALIDATION_FAILED", send("GET", SALES + "?status=UNKNOWN", null, null));
        assertError(400, "VALIDATION_FAILED", send("GET", SALES + "?integrationStatus=UNKNOWN", null, null));
        assertError(400, "VALIDATION_FAILED", send("GET", SALES + "?from=2026-12-02T00:00:00Z&to=2026-12-01T00:00:00Z", null, null));
    }

    // 과거 직원이 이동·비활성화되어도 판매 당시 매장에서 스냅샷을 읽고, 타 매장에서는 숨긴다.
    @Test
    void keepsHistoricalSaleSnapshotWithoutExposingOtherStores() throws Exception {
        assertEquals(200, login(token(send("GET", CSRF, null, null))).statusCode());
        var current = send("GET", SALES + "/60", null, null);
        assertEquals(200, current.statusCode(), current.body());
        var sale = json.readTree(current.body());
        assertEquals("10", sale.path("storeId").asString());
        assertEquals("2026-12-01T00:00:10Z", sale.path("completedAt").asString());
        var line = sale.path("items").get(0);
        assertEquals("판매 당시 티셔츠", line.path("productName").asString());
        assertEquals("22000", line.path("paidAmount").asString());
        assertEquals(31L, jdbc.sql("SELECT employee_id FROM sales WHERE id=60").query(Long.class).single());

        assertError(404, "NOT_FOUND", send("GET", SALES + "/62", null, null));
        assertError(404, "NOT_FOUND", send("GET", SALES + "/9223372036854775808", null, null));
        LOOKUP_STATUS.set(503);
        assertError(503, "ERP_UNAVAILABLE", send("GET", SALES + "/60", null, null));
    }

    // 같은 요청이나 다른 멱등 키를 사용한 같은 거래는 기존 판매·ERP 예약과 금액 스냅샷을 반환한다.
    @Test
    void createsAndReplaysASaleWithOneReservationAndPriceSnapshot() throws Exception {
        assertEquals(200, login(token(send("GET", CSRF, null, null))).statusCode());
        String csrf = token(send("GET", CSRF, null, null));
        String request = saleRequest("CREATE-ONE", "SEOUL-01", "ts-nm", 2);
        var first = createSale(csrf, "sale-key-one", request);
        assertEquals(201, first.statusCode(), first.body());
        var sale = json.readTree(first.body());
        assertEquals("PENDING_PAYMENT", sale.path("status").asString());
        assertEquals("40000", sale.path("items").get(0).path("paidAmount").asString());
        assertEquals("1", Long.toString(jdbc.sql("SELECT COUNT(*) FROM sales WHERE external_transaction_id='CREATE-ONE'")
                .query(Long.class).single()));
        assertEquals(1, RESERVATION_CALLS.get());
        assertEquals(1, ERP_RESERVATIONS.size());

        var repeated = createSale(csrf, "sale-key-one", request);
        assertEquals(201, repeated.statusCode(), repeated.body());
        assertEquals(sale, json.readTree(repeated.body()));
        var sameBusiness = createSale(csrf, "sale-key-alias", request);
        assertEquals(201, sameBusiness.statusCode(), sameBusiness.body());
        assertEquals(sale, json.readTree(sameBusiness.body()));
        assertEquals(1, RESERVATION_CALLS.get());
        assertEquals(1, PRODUCT_CALLS.get());
        assertError(409, "IDEMPOTENCY_CONFLICT",
                createSale(csrf, "sale-key-alias", saleRequest("CREATE-ONE", "SEOUL-01", "TS-NM", 3)));
    }

    // ERP가 예약 후 응답을 잃었을 때 대기 중인 판매는 숨기고 같은 예약 키로 복원한다.
    @Test
    void recoversFromLostErpReservationResponseUsingSameBusinessKey() throws Exception {
        assertEquals(200, login(token(send("GET", CSRF, null, null))).statusCode());
        String csrf = token(send("GET", CSRF, null, null));
        String request = saleRequest("CREATE-RETRY", "SEOUL-01", "TS-NM", 1);

        RESERVATION_STATUS.set(503);
        assertError(503, "ERP_UNAVAILABLE", createSale(csrf, "sale-key-retry", request));
        assertEquals(1, ERP_RESERVATIONS.size());
        var pending = send("GET", SALES + "?clientSaleId=CREATE-RETRY", null, null);
        assertEquals(200, pending.statusCode(), pending.body());
        assertEquals(0, json.readTree(pending.body()).path("items").size());

        RESERVATION_STATUS.set(201);
        var recovered = createSale(csrf, "sale-key-retry", request);
        assertEquals(201, recovered.statusCode(), recovered.body());
        assertEquals(2, RESERVATION_CALLS.get());
        assertEquals(1, ERP_RESERVATIONS.size());
        assertEquals(1, PRODUCT_CALLS.get());
        assertEquals(1L, jdbc.sql("""
                SELECT COUNT(*) FROM sales WHERE external_transaction_id='CREATE-RETRY' AND erp_reservation_id IS NOT NULL
                """).query(Long.class).single());
    }

    // 다른 매장 단말과 CSRF 누락을 거절하고, 재고가 부족한 건은 결제 대기 목록에 표시하지 않는다.
    @Test
    void rejectsUnauthorizedTerminalAndUnreservableStock() throws Exception {
        assertEquals(200, login(token(send("GET", CSRF, null, null))).statusCode());
        String csrf = token(send("GET", CSRF, null, null));
        var request = saleRequest("CREATE-FAIL", "SEOUL-01", "TS-NM", 1);
        assertError(403, "CSRF_INVALID", createSale(null, "fail-key", request));
        assertError(400, "VALIDATION_FAILED", createSale(csrf, null, request));
        assertError(403, "FORBIDDEN",
                createSale(csrf, "fail-key", saleRequest("CREATE-FAIL", "BUSAN-01", "TS-NM", 1)));
        assertEquals(0, RESERVATION_CALLS.get());
        assertEquals(0, PRODUCT_CALLS.get());

        RESERVATION_STATUS.set(409);
        assertError(409, "RESERVATION_REJECTED", createSale(csrf, "fail-key", request));
        assertEquals(0, ERP_RESERVATIONS.size());
        var pending = send("GET", SALES + "?clientSaleId=CREATE-FAIL", null, null);
        assertEquals(0, json.readTree(pending.body()).path("items").size());
    }

    // 같은 거래의 동시 생성 요청은 결과가 같고 로컬 판매와 ERP 예약을 각각 한 번만 남긴다.
    @Test
    void concurrentSaleCreationDoesNotDuplicateTheLocalSaleOrErpReservation() throws Exception {
        assertEquals(200, login(token(send("GET", CSRF, null, null))).statusCode());
        String csrf = token(send("GET", CSRF, null, null));
        String data = saleRequest("CREATE-CONCURRENT", "SEOUL-01", "TS-NM", 1);
        try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var first = workers.submit(() -> createSale(csrf, "parallel-sale", data));
            var second = workers.submit(() -> createSale(csrf, "parallel-sale", data));
            var a = first.get();
            var b = second.get();
            assertEquals(201, a.statusCode(), a.body());
            assertEquals(201, b.statusCode(), b.body());
            assertEquals(json.readTree(a.body()), json.readTree(b.body()));
        }
        assertEquals(1L, jdbc.sql("SELECT COUNT(*) FROM sales WHERE external_transaction_id='CREATE-CONCURRENT'")
                .query(Long.class).single());
        assertEquals(1, ERP_RESERVATIONS.size());
    }

    // 모의 결제와 ERP 확정 뒤에만 영수증을 제공하며 다시 결제해도 같은 결제 결과를 복원한다.
    @Test
    void completesSaleAndProvidesReceiptAfterErpConfirmation() throws Exception {
        var sale = beginPayment("CREATE-PAID");
        assertError(409, "STATE_CONFLICT", send("GET", sale.path() + "/receipt", null, null));
        assertError(404, "NOT_FOUND", pay(new Checkout(SALES + "/62", sale.csrf()), "other-store", "PAY-OTHER"));
        assertError(403, "CSRF_INVALID", pay(new Checkout(sale.path(), null), "pay-key", "PAY-ONE"));
        var first = pay(sale, "pay-key", "PAY-ONE");
        assertEquals(201, first.statusCode(), first.body());
        var payment = json.readTree(first.body());
        assertEquals("SUCCEEDED", payment.path("status").asString());
        assertEquals("40000", payment.path("amount").asString());
        var replay = pay(sale, "pay-alias", "PAY-ONE");
        assertEquals(201, replay.statusCode(), replay.body());
        assertEquals(payment, json.readTree(replay.body()));
        assertError(409, "IDEMPOTENCY_CONFLICT", pay(sale, "pay-key", "PAY-DIFFERENT"));
        assertError(409, "STATE_CONFLICT", pay(sale, "new-key", "PAY-DIFFERENT"));
        assertEquals(1, SALE_POSTS.get());

        var list = send("GET", sale.path() + "/payments?clientPaymentId=PAY-ONE", null, null);
        assertEquals(200, list.statusCode(), list.body());
        assertEquals(payment, json.readTree(list.body()).path("items").get(0));
        assertEquals(payment, json.readTree(send("GET", sale.path() + "/payments/"
                + payment.path("paymentId").asString(), null, null).body()));
        var receipt = send("GET", sale.path() + "/receipt", null, null);
        assertEquals(200, receipt.statusCode(), receipt.body());
        var result = json.readTree(receipt.body());
        assertEquals("2026-12-01T08:00:00Z", result.path("completedAt").asString());
        assertEquals("40000", result.path("paidAmount").asString());
    }

    // ERP가 확정 뒤 응답을 잃어도 상태를 먼저 조회해 재전송 없이 완료 시각을 복원한다.
    @Test
    void recoversLostErpConfirmationByLookingUpTheOriginalSale() throws Exception {
        var sale = beginPayment("CREATE-LOST");
        loseSaleResponse = true;
        assertEquals(201, pay(sale, "lost-key", "PAY-LOST").statusCode());
        var pending = json.readTree(send("GET", sale.path(), null, null).body());
        assertEquals("PENDING_ERP", pending.path("status").asString());
        assertEquals("RETRY_PENDING", pending.path("integrationStatus").asString());
        assertError(409, "STATE_CONFLICT", send("GET", sale.path() + "/receipt", null, null));

        due("CREATE-LOST");
        dispatch.sendDue();
        assertEquals(1, SALE_LOOKUPS.get());
        assertEquals(1, SALE_POSTS.get());
        assertEquals(1, ERP_SALES.size());
        assertEquals(200, send("GET", sale.path() + "/receipt", null, null).statusCode());
    }

    // 일시 장애는 ERP 확정 없이 세 번만 재시도하고 권한 거절은 즉시 운영자 확인으로 남긴다.
    @Test
    void limitsRetriesAndKeepsUnconfirmedSalesPending() throws Exception {
        var sale = beginPayment("CREATE-OUTAGE");
        SALE_STATUS.set(503);
        assertEquals(201, pay(sale, "outage-key", "PAY-OUTAGE").statusCode());
        assertSaleIntegrationFilter("RETRY_PENDING", "CREATE-OUTAGE");
        for (int expected : new int[]{5, 30, 120}) {
            long delay = jdbc.sql("""
                    SELECT TIMESTAMPDIFF(SECOND, UTC_TIMESTAMP(6), next_attempt_at) FROM integration_outbox
                    WHERE external_transaction_id='CREATE-OUTAGE'
                    """).query(Long.class).single();
            assertTrue(delay >= expected - 2 && delay <= expected, "scheduled retry " + delay);
            due("CREATE-OUTAGE");
            dispatch.sendDue();
        }
        dispatch.sendDue();
        assertEquals(4, SALE_POSTS.get());
        assertEquals(3, SALE_LOOKUPS.get());
        assertTrue(ERP_SALES.isEmpty());
        assertEquals("REQUIRES_REVIEW", json.readTree(send("GET", sale.path(), null, null).body())
                .path("integrationStatus").asString());
        assertError(409, "STATE_CONFLICT", send("GET", sale.path() + "/receipt", null, null));

        assertSaleIntegrationFilter("REQUIRES_REVIEW", "CREATE-OUTAGE");
        var forbidden = beginPayment("CREATE-ERP-FORBIDDEN");
        SALE_STATUS.set(403);
        assertEquals(201, pay(forbidden, "forbidden-key", "PAY-FORBIDDEN").statusCode());
        dispatch.sendDue();
        assertEquals(5, SALE_POSTS.get());
        assertEquals("REQUIRES_REVIEW", json.readTree(send("GET", forbidden.path(), null, null).body())
                .path("integrationStatus").asString());
    }

    // 업무 상태와 ERP 연동 상태를 같이 검색해도 해당 거래의 결과를 찾는다.
    private void assertSaleIntegrationFilter(String integrationStatus, String transaction) throws Exception {
        var response = send("GET", SALES + "?status=PENDING_ERP&integrationStatus=" + integrationStatus
                + "&clientSaleId=" + transaction, null, null);
        assertEquals(200, response.statusCode(), response.body());
        var items = json.readTree(response.body()).path("items");
        assertEquals(1, items.size());
        assertEquals(integrationStatus, items.get(0).path("integrationStatus").asString());
        assertEquals(transaction, items.get(0).path("clientSaleId").asString());
    }

    // 동시에 결제 버튼을 눌러도 한 결제와 한 ERP 판매 전송만 남는다.
    @Test
    void concurrentPaymentCreatesOnePaymentAndOneErpSale() throws Exception {
        var sale = beginPayment("CREATE-PAY-PARALLEL");
        try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var a = workers.submit(() -> pay(sale, "parallel-pay", "PAY-PARALLEL"));
            var b = workers.submit(() -> pay(sale, "parallel-pay", "PAY-PARALLEL"));
            var first = a.get();
            var second = b.get();
            assertEquals(201, first.statusCode(), first.body());
            assertEquals(201, second.statusCode(), second.body());
            assertEquals(json.readTree(first.body()), json.readTree(second.body()));
        }
        assertEquals(1, SALE_POSTS.get());
        assertEquals(1, ERP_SALES.size());
        assertEquals(1L, jdbc.sql("""
                SELECT COUNT(*) FROM payment p JOIN sales s ON s.id=p.sales_id
                WHERE s.external_transaction_id = 'CREATE-PAY-PARALLEL'
                """).query(Long.class).single());
    }

    // 취소는 자기 매장과 CSRF를 확인하고 반환을 한 번만 수행한다.
    @Test
    void cancelsUnpaidSaleAndReplaysTheSameCancellation() throws Exception {
        var checkout = beginPayment("CREATE-CANCEL-ONE");
        assertError(404, "NOT_FOUND", cancel(new Checkout(SALES + "/62", checkout.csrf()), "other-store", "{}"));
        assertError(403, "CSRF_INVALID", cancel(new Checkout(checkout.path(), null), "cancel-one", "{}"));
        assertError(400, "VALIDATION_FAILED", cancel(checkout, "cancel-one", "{\"reason\":null}"));
        assertError(400, "VALIDATION_FAILED", cancel(checkout, "cancel-one", "{\"reason\":\"\",\"storeId\":20}"));
        assertEquals(0, RELEASE_CALLS.get());
        var closed = cancel(checkout, "cancel-one", "{\"reason\":\"고객 요청\"}");
        assertEquals(200, closed.statusCode(), closed.body());
        var result = json.readTree(closed.body());
        assertEquals("CANCELLED", result.path("status").asString());
        assertEquals("SUCCEEDED", result.path("integrationStatus").asString());
        assertEquals(result, json.readTree(cancel(checkout, "cancel-one", "{\"reason\":\"고객 요청\"}").body()));
        assertEquals(result, json.readTree(cancel(checkout, "cancel-alias", "{\"reason\":\"고객 요청\"}").body()));
        assertError(409, "IDEMPOTENCY_CONFLICT", cancel(checkout, "cancel-one", "{\"reason\":\"다른 사유\"}"));
        assertError(409, "STATE_CONFLICT", pay(checkout, "cancelled-pay", "PAY-CANCELLED"));
        assertError(409, "STATE_CONFLICT", send("GET", checkout.path() + "/receipt", null, null));
        assertEquals(1, RELEASE_CALLS.get());
        assertEquals(1, RELEASED_RESERVATIONS.size());
    }

    // 예약 해제 응답을 잃으면 결제를 차단하고 같은 취소 키로 ERP 결과를 복구한다.
    @Test
    void resumesCancellationAfterLostReleaseResponseAndBlocksPayment() throws Exception {
        var checkout = beginPayment("CREATE-CANCEL-LOST");
        loseReleaseResponse = true;
        assertError(503, "ERP_UNAVAILABLE", cancel(checkout, "cancel-lost", "{}"));
        assertEquals(1, RELEASED_RESERVATIONS.size());
        var pending = send("GET", checkout.path(), null, null);
        assertEquals("CANCEL_PENDING", json.readTree(pending.body()).path("status").asString());
        assertError(409, "STATE_CONFLICT", pay(checkout, "lost-cancel-pay", "PAY-LOST-CANCEL"));
        loseReleaseResponse = false;
        var second = cancel(checkout, "cancel-lost", "{}");
        assertEquals(200, second.statusCode(), second.body());
        assertEquals("CANCELLED", json.readTree(second.body()).path("status").asString());
        assertEquals(2, RELEASE_CALLS.get());
        assertEquals(1, RELEASED_RESERVATIONS.size());
    }

    // 결제가 판매 행을 먼저 변경한 경우와 ERP 해제가 거절된 경우를 확인한다.
    @Test
    void neverReleasesPaidSaleAndMarksPermanentErpRejectionForReview() throws Exception {
        var paid = beginPayment("CREATE-CANCEL-PAID");
        SALE_STATUS.set(503);
        assertEquals(201, pay(paid, "paid-first", "PAY-BEFORE-CANCEL").statusCode());
        assertError(409, "STATE_CONFLICT", cancel(paid, "paid-first-cancel", "{}"));
        assertEquals(0, RELEASE_CALLS.get());
        var rejected = beginPayment("CREATE-CANCEL-REJECT");
        RELEASE_STATUS.set(409);
        assertError(409, "STATE_CONFLICT", cancel(rejected, "cancel-reject", "{}"));
        var current = json.readTree(send("GET", rejected.path(), null, null).body());
        assertEquals("CANCEL_PENDING", current.path("status").asString());
        assertEquals("REQUIRES_REVIEW", current.path("integrationStatus").asString());
        assertTrue(RELEASED_RESERVATIONS.isEmpty());
    }

    // 결제와 취소를 동시에 요청해도 두 작업 중 한쪽만 성공한다.
    @Test
    void concurrentCancellationAndPaymentDoNotBothSucceed() throws Exception {
        var checkout = beginPayment("CREATE-CANCEL-RACE");
        try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var release = workers.submit(() -> cancel(checkout, "cancel-race", "{}"));
            var payment = workers.submit(() -> pay(checkout, "pay-race", "PAY-CANCEL-RACE"));
            var a = release.get();
            var b = payment.get();
            if (a.statusCode() == 200) {
                assertError(409, "STATE_CONFLICT", b);
                assertEquals(1, RELEASED_RESERVATIONS.size());
                assertTrue(ERP_SALES.isEmpty());
            } else {
                assertEquals(201, b.statusCode(), b.body());
                assertError(409, "STATE_CONFLICT", a);
                assertEquals(1, ERP_SALES.size());
                assertTrue(RELEASED_RESERVATIONS.isEmpty());
            }
        }
    }

    private HttpResponse<String> cancel(Checkout checkout, String key, String body) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + checkout.path() + "/cancellations"))
                .header("Idempotency-Key", key).header("Content-Type", "application/json");
        if (checkout.csrf() != null) {
            req.header("X-CSRF-Token", checkout.csrf());
        }
        return browser.send(req.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    // POS는 실제 판매 완료 시각과 매장을 확인한 후 ERP 반품을 접수하고 검수 결과를 갱신한다.
    @Test
    void submitsReturnAndReadsErpInspectionFromTheOriginalStore() throws Exception {
        var checkout = beginPayment("CREATE-RETURN");
        var request = returnBody("RETURN-ONE", 1);
        assertError(409, "STATE_CONFLICT", requestReturn(checkout, "sale-is-unpaid", request));
        assertError(404, "NOT_FOUND", requestReturn(new Checkout(SALES + "/62", checkout.csrf()), "other-store", request));
        confirmationAt = java.time.Instant.now().minusSeconds(1).toString();
        assertEquals(201, pay(checkout, "pay-return", "PAY-RETURN").statusCode());
        assertError(409, "QUANTITY_LIMIT_EXCEEDED", requestReturn(checkout, "qty-limit", returnBody("RETURN-TOO-MANY", 3)));
        assertEquals(0, RETURN_POSTS.get());

        var created = requestReturn(checkout, "return-one", request);
        assertEquals(201, created.statusCode(), created.body());
        var returnRecord = json.readTree(created.body());
        assertEquals("REQUESTED", returnRecord.path("status").asString());
        assertEquals(returnRecord, json.readTree(requestReturn(checkout, "return-alias", request).body()));
        assertError(409, "IDEMPOTENCY_CONFLICT", requestReturn(checkout, "return-one", returnBody("RETURN-ONE", 2)));
        assertEquals(1, RETURN_POSTS.get());

        returnPhase = "INSPECTED";
        String path = checkout.path() + "/returns/" + returnRecord.path("returnId").asString();
        var inspected = send("GET", path, null, null);
        assertEquals(200, inspected.statusCode(), inspected.body());
        assertEquals("INSPECTED", json.readTree(inspected.body()).path("status").asString());
        assertEquals(1, json.readTree(inspected.body()).path("items").get(0).path("normalQuantity").asInt());
        assertEquals("INSPECTED", json.readTree(send("GET", checkout.path() + "/returns?clientReturnId=RETURN-ONE", null, null)
                .body()).path("items").get(0).path("status").asString());

        dispatch.send("pos-return-refund-" + returnRecord.path("returnId").asString());
        var refunded = json.readTree(send("GET", path, null, null).body());
        assertEquals("SUCCEEDED", refunded.path("refundStatus").asString());
        assertEquals("20000", refunded.path("refundedAmount").asString());
        assertEquals("SUCCEEDED", refunded.path("refundIntegrationStatus").asString());
        assertEquals(1, REFUND_POSTS.get());
    }

    // 첫 환불 응답을 잃어도 같은 ERP 완료 건을 찾고, 원 단위 나머지는 누적 수량으로 정산한다.
    @Test
    void posPartialRefundRecoversResponseAndSettlesRoundingRemainder() throws Exception {
        var checkout = beginPayment("CREATE-ROUND-PARTIAL");
        jdbc.sql("""
                UPDATE sales_item i JOIN sales s ON s.id=i.sales_id SET i.quantity=3,i.paid_amount=10000
                WHERE s.external_transaction_id='CREATE-ROUND-PARTIAL'
                """).update();
        confirmationAt = java.time.Instant.now().minusSeconds(1).toString();
        assertEquals(201, pay(checkout, "pay-round", "PAY-ROUND").statusCode());

        var first = requestReturn(checkout, "refund-1", returnBody("ROUND-ONE", 1));
        assertEquals(201, first.statusCode(), first.body());
        String firstId = json.readTree(first.body()).path("returnId").asString();
        String firstKey = "pos-return-refund-" + firstId;
        returnPhase = "INSPECTED";
        assertEquals("PENDING", json.readTree(send("GET", checkout.path() + "/returns/" + firstId, null, null).body())
                .path("refundIntegrationStatus").asString());
        loseRefundResponse = true;
        dispatch.send(firstKey);
        assertEquals("RETRY_PENDING", jdbc.sql("SELECT status FROM integration_outbox WHERE event_id=:key")
                .param("key", firstKey).query(String.class).single());
        due("CREATE-ROUND-PARTIAL");
        dispatch.send(firstKey);
        assertEquals(1, REFUND_POSTS.get());
        assertEquals("3333", json.readTree(send("GET", checkout.path() + "/returns/" + firstId, null, null).body())
                .path("refundedAmount").asString());

        returnPhase = "REQUESTED";
        loseRefundResponse = false;
        var second = requestReturn(checkout, "refund-2", returnBody("ROUND-TWO", 2));
        assertEquals(201, second.statusCode(), second.body());
        String secondId = json.readTree(second.body()).path("returnId").asString();
        returnPhase = "INSPECTED";
        send("GET", checkout.path() + "/returns/" + secondId, null, null);
        dispatch.send("pos-return-refund-" + secondId);
        var done = json.readTree(send("GET", checkout.path() + "/returns/" + secondId, null, null).body());
        assertEquals("6667", done.path("refundedAmount").asString());
        assertEquals("SUCCEEDED", done.path("refundIntegrationStatus").asString());
        assertEquals("10000/2", jdbc.sql("""
                SELECT SUM(r.amount),COUNT(r.erp_refund_reference) FROM refund r
                JOIN payment p ON p.id=r.payment_id JOIN sales s ON s.id=p.sales_id
                WHERE s.external_transaction_id='CREATE-ROUND-PARTIAL'
                """).query((row, index) -> row.getInt(1) + "/" + row.getInt(2)).single());
    }

    // 응답 유실 뒤 새 ERP 반품을 만들지 않고 업무 ID로 복구하며 최초 POS 접수 시각을 유지한다.
    @Test
    void recoversLostReturnResponseByBusinessReference() throws Exception {
        var checkout = beginPayment("CREATE-RETURN-LOST");
        confirmationAt = java.time.Instant.now().minusSeconds(1).toString();
        assertEquals(201, pay(checkout, "pay-return-lost", "PAY-RETURN-LOST").statusCode());
        var request = returnBody("RETURN-LOST", 2);
        loseReturnResponse = true;
        assertError(503, "ERP_UNAVAILABLE", requestReturn(checkout, "return-lost", request));
        assertEquals(1, ERP_RETURNS.size());
        var recovered = requestReturn(checkout, "return-lost", request);
        assertEquals(201, recovered.statusCode(), recovered.body());
        assertEquals(1, RETURN_POSTS.get());
        assertEquals(java.time.Instant.parse(ERP_RETURNS.get("RETURN-LOST").path("requestedAt").asString()),
                java.time.Instant.parse(json.readTree(recovered.body()).path("requestedAt").asString()));
    }

    // 오래된 완료 판매의 신규 반품을 ERP에 보내기 전에 차단한다.
    @Test
    void rejectsAnExpiredPosReturnBeforeSendingToErp() throws Exception {
        var checkout = beginPayment("CREATE-EXPIRED-RETURN");
        confirmationAt = java.time.Instant.now().minus(java.time.Duration.ofDays(8)).toString();
        assertEquals(201, pay(checkout, "pay-expired-return", "PAY-EXPIRED-RETURN").statusCode());
        assertError(409, "RETURN_WINDOW_EXPIRED", requestReturn(checkout, "expired-return", returnBody("RETURN-EXPIRED", 1)));
        assertEquals(0, RETURN_POSTS.get());
    }

    private static String returnBody(String reference, int quantity) {
        return """
                {"clientReturnId":"%s","items":[{"externalItemId":"LINE-1","quantity":%d}]}
                """.formatted(reference, quantity);
    }

    private HttpResponse<String> requestReturn(Checkout checkout, String key, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + checkout.path() + "/returns"))
                .header("Content-Type", "application/json").header("Idempotency-Key", key)
                .header("X-CSRF-Token", checkout.csrf());
        return browser.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private void due(String transaction) {
        jdbc.sql("UPDATE integration_outbox SET next_attempt_at = UTC_TIMESTAMP(6) WHERE external_transaction_id = :id")
                .param("id", transaction).update();
    }

    private Checkout beginPayment(String transaction) throws Exception {
        assertEquals(200, login(token(send("GET", CSRF, null, null))).statusCode());
        var csrf = token(send("GET", CSRF, null, null));
        var recent = createSale(csrf, transaction, saleRequest(transaction, "SEOUL-01", "TS-NM", 2));
        assertEquals(201, recent.statusCode(), recent.body());
        return new Checkout(SALES + "/" + json.readTree(recent.body()).path("saleId").asString(), csrf);
    }

    private HttpResponse<String> pay(Checkout sale, String key, String reference) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + sale.path() + "/payments"))
                .header("Content-Type", "application/json").header("Idempotency-Key", key);
        if (sale.csrf() != null) {
            request.header("X-CSRF-Token", sale.csrf());
        }
        return browser.send(request.POST(HttpRequest.BodyPublishers.ofString(
                "{\"clientPaymentId\":\"" + reference + "\"}")).build(), HttpResponse.BodyHandlers.ofString());
    }

    private record Checkout(String path, String csrf) {
    }

    private static String saleRequest(String transaction, String terminal, String sku, int quantity) {
        return """
                {"clientSaleId":"%s","terminalId":"%s","items":[{"skuId":"%s","quantity":%d}]}
                """.formatted(transaction, terminal, sku, quantity);
    }

    private HttpResponse<String> createSale(String csrf, String key, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + SALES))
                .header("Content-Type", "application/json");
        if (csrf != null) {
            request.header("X-CSRF-Token", csrf);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return browser.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> login(String csrf) throws Exception {
        return send("POST", SESSIONS, csrf,
                "{\"loginId\":\"" + LOGIN_ID + "\",\"password\":\"" + PASSWORD + "\"}");
    }

    private HttpResponse<String> send(String method, String path, String csrf, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (csrf != null) {
            request.header("X-CSRF-Token", csrf);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return browser.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String token(HttpResponse<String> response) {
        return json.readTree(response.body()).path("token").asString();
    }

    private String sessionCookie() {
        return cookies.getCookieStore().getCookies().stream().filter(cookie -> COOKIE.equals(cookie.getName()))
                .findFirst().orElseThrow().getValue();
    }

    private void assertError(int status, String code, HttpResponse<String> response) {
        assertEquals(status, response.statusCode(), response.body());
        var result = json.readTree(response.body());
        assertEquals(code, result.path("code").asString(), response.body());
        assertEquals(response.headers().firstValue("X-Trace-Id").orElseThrow(), result.path("traceId").asString());
    }

    private static HttpServer startErp() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/oauth2/token", PosSessionIntegrationTests::issueScopedToken);
            server.createContext(PRODUCTS, PosSessionIntegrationTests::products);
            server.createContext(SALES, PosSessionIntegrationTests::erpSale);
            server.createContext("/api/v1/returns", PosSessionIntegrationTests::erpReturn);
            server.createContext("/api/v1/inventory-reservations", PosSessionIntegrationTests::reserve);
            server.createContext("/api/v1/inventories", PosSessionIntegrationTests::inventory);
            server.createContext("/api/v1/employees/EMP-30/pos-access", request -> {
                LOOKUPS.incrementAndGet();
                if (!"locationId=STORE-SEOUL".equals(request.getRequestURI().getQuery())
                        || !"Bearer pos-staff".equals(request.getRequestHeaders().getFirst("Authorization"))) {
                    respond(request, 400, "{}");
                    return;
                }
                respond(request, LOOKUP_STATUS.get(), """
                        {"employeeCode":"EMP-30","employmentStatus":"ACTIVE","locationId":"STORE-SEOUL"}
                        """);
            });
            server.start();
            return server;
        } catch (IOException error) {
            throw new IllegalStateException("ERP 테스트 서버를 시작할 수 없습니다.", error);
        }
    }

    private static void issueScopedToken(HttpExchange request) throws IOException {
        var form = new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        var scope = java.net.URLDecoder.decode(form, StandardCharsets.UTF_8).split("scope=", 2)[1];
        String token = switch (scope) {
            case "pos-staff:read" -> "pos-staff";
            case "catalog:read" -> "pos-products";
            case "inventory:read" -> "pos-inventory";
            case "reservations:write" -> "pos-reservation";
            case "sales:write" -> "pos-sale-write";
            case "sales:read" -> "pos-sale-read";
            case "returns:read" -> "pos-return-read";
            case "returns:write" -> "pos-return-write";
            default -> throw new IllegalArgumentException("테스트에서 정의하지 않은 권한");
        };
        respond(request, 200, """
                {"access_token":"%s","token_type":"Bearer","expires_in":300,"scope":"%s"}
                """.formatted(token, scope));
    }

    private static void products(HttpExchange request) throws IOException {
        PRODUCT_CALLS.incrementAndGet();
        if (!"Bearer pos-products".equals(request.getRequestHeaders().getFirst("Authorization"))) {
            respond(request, 403, "{}");
            return;
        }
        var query = request.getRequestURI().getRawQuery();
        if (query.contains("q=") && !query.contains("q=TS-NM")
                && (!query.contains("q=A%2BB%26C") || !query.contains("barcode=0070"))) {
            respond(request, 400, "{}");
            return;
        }
        respond(request, CATALOG_STATUS.get(), """
                {"items":[{"productId":"1","name":"티셔츠","categoryId":"2","seasonId":null,
                "skus":[{"skuId":"TS-NM","barcode":"0070","color":"네이비","size":"M","basePrice":"20000"}]}],
                "page":1,"size":5,"hasNext":false}
                """);
    }

    private static void release(HttpExchange request) throws IOException {
        RELEASE_CALLS.incrementAndGet();
        String key = request.getRequestHeaders().getFirst("Idempotency-Key");
        String path = request.getRequestURI().getPath();
        String reservation = path.substring(path.lastIndexOf('/') + 1);
        if (!"Bearer pos-reservation".equals(request.getRequestHeaders().getFirst("Authorization"))
                || key == null || !key.startsWith("pos-sale-cancel-") || !ERP_RESERVATIONS.containsValue(reservation)) {
            respond(request, 403, "{}");
            return;
        }
        if (RELEASE_STATUS.get() != 204) {
            respond(request, RELEASE_STATUS.get(), "{}");
            return;
        }
        var existing = RELEASED_RESERVATIONS.putIfAbsent(reservation, key);
        if (existing != null && !existing.equals(key)) {
            respond(request, 409, "{}");
            return;
        }
        if (loseReleaseResponse) {
            respond(request, 503, "{}");
            return;
        }
        try (request) {
            request.sendResponseHeaders(204, -1);
        }
    }

    private static void reserve(HttpExchange request) throws IOException {
        if ("DELETE".equals(request.getRequestMethod())) {
            release(request);
            return;
        }
        RESERVATION_CALLS.incrementAndGet();
        var body = new tools.jackson.databind.json.JsonMapper().readTree(request.getRequestBody());
        String key = request.getRequestHeaders().getFirst("Idempotency-Key");
        if (!"Bearer pos-reservation".equals(request.getRequestHeaders().getFirst("Authorization"))
                || key == null || !key.equals(body.path("reservationRequestId").asString())
                || !"STORE-SEOUL".equals(body.path("locationId").asString())) {
            respond(request, 403, "{}");
            return;
        }
        if (RESERVATION_STATUS.get() == 409) {
            respond(request, 409, "{\"code\":\"INSUFFICIENT_STOCK\"}");
            return;
        }
        String reservationId = ERP_RESERVATIONS.computeIfAbsent(key, ignored -> "RSV-" + key);
        if (RESERVATION_STATUS.get() == 503) {
            respond(request, 503, "{}");
            return;
        }
        respond(request, 201, """
                {"reservationId":"%s","reservationRequestId":"%s","externalTransactionId":"%s",
                 "locationId":"STORE-SEOUL","status":"ACTIVE","items":%s}
                """.formatted(reservationId, key, body.path("externalTransactionId").asString(), body.path("items")));
    }

    private static void erpSale(HttpExchange request) throws IOException {
        var bearer = request.getRequestHeaders().getFirst("Authorization");
        if ("GET".equals(request.getRequestMethod())) {
            SALE_LOOKUPS.incrementAndGet();
            if (!"Bearer pos-sale-read".equals(bearer)) {
                respond(request, 403, "{}");
                return;
            }
            String key = java.util.Arrays.stream(request.getRequestURI().getQuery().split("&"))
                    .filter(term -> term.startsWith("externalTransactionId=")).findFirst().orElseThrow()
                    .substring("externalTransactionId=".length());
            respond(request, 200, "{\"items\":[" + ERP_SALES.getOrDefault(key, "") + "],\"hasNext\":false}");
            return;
        }
        SALE_POSTS.incrementAndGet();
        var body = new tools.jackson.databind.json.JsonMapper().readTree(request.getRequestBody());
        if (!"Bearer pos-sale-write".equals(bearer) || request.getRequestHeaders().getFirst("Idempotency-Key") == null
                || !ERP_RESERVATIONS.containsValue(body.path("reservationId").asString())
                || !body.path("paidAt").isString() || !body.path("paymentId").asString().startsWith("PAY-")) {
            respond(request, 403, "{}");
            return;
        }
        if (SALE_STATUS.get() != 201) {
            respond(request, SALE_STATUS.get(), "{}");
            return;
        }
        String transaction = body.path("externalTransactionId").asString();
        var result = ERP_SALES.computeIfAbsent(transaction, ignored -> """
                {"sourceSystem":"POS","externalTransactionId":"%s","reservationId":"%s","locationId":"STORE-SEOUL",
                 "status":"COMPLETED","confirmedAt":"%s","items":%s}
                """.formatted(transaction, body.path("reservationId").asString(), confirmationAt, body.path("items")));
        respond(request, loseSaleResponse ? 503 : 201, result);
    }

    private static void erpReturn(HttpExchange request) throws IOException {
        var bearer = request.getRequestHeaders().getFirst("Authorization");
        var path = request.getRequestURI().getPath();
        if (path.endsWith("/refund-confirmations")) {
            erpRefund(request, bearer, path.split("/")[4]);
            return;
        }
        if ("POST".equals(request.getRequestMethod())) {
            RETURN_POSTS.incrementAndGet();
            var key = request.getRequestHeaders().getFirst("Idempotency-Key");
            if (!"Bearer pos-return-write".equals(bearer) || key == null || !key.startsWith("pos-return-")) {
                respond(request, 403, "{}");
                return;
            }
            var body = new tools.jackson.databind.json.JsonMapper().readTree(request.getRequestBody());
            var reference = body.path("externalReturnId").asString();
            ERP_RETURNS.putIfAbsent(reference, body);
            respond(request, loseReturnResponse ? 503 : 201, integratedReturn(ERP_RETURNS.get(reference)));
            return;
        }
        if (!"Bearer pos-return-read".equals(bearer)) {
            respond(request, 403, "{}");
            return;
        }
        if ("/api/v1/returns".equals(path)) {
            var filter = request.getRequestURI().getQuery().split("&")[0].substring("externalReturnId=".length());
            var body = ERP_RETURNS.get(filter);
            respond(request, 200, "{\"items\":[" + (body == null ? "" : integratedReturn(body)) + "],\"hasNext\":false}");
            return;
        }
        String id = path.substring(path.lastIndexOf('/') + 1);
        var body = ERP_RETURNS.get(id.substring(4));
        respond(request, body == null ? 404 : 200, body == null ? "{}" : integratedReturn(body));
    }

    // ERP 완료 저장 이후 응답을 잃은 경우 같은 환불의 GET만 성공하도록 재현한다.
    private static void erpRefund(HttpExchange request, String bearer, String id) throws IOException {
        if ("GET".equals(request.getRequestMethod()) && "Bearer pos-return-read".equals(bearer)) {
            respond(request, 200, "{\"items\":[" + ERP_REFUNDS.getOrDefault(id, "") + "],\"hasNext\":false}");
            return;
        }
        if (!"POST".equals(request.getRequestMethod()) || !"Bearer pos-return-write".equals(bearer)) {
            respond(request, 403, "{}");
            return;
        }
        var body = new tools.jackson.databind.json.JsonMapper().readTree(request.getRequestBody());
        String key = body.path("externalRefundId").asString();
        if (!key.equals(request.getRequestHeaders().getFirst("Idempotency-Key"))) {
            respond(request, 403, "{}");
            return;
        }
        REFUND_POSTS.incrementAndGet();
        String result = """
                {"refundId":"RF-%s","returnId":"%s","externalRefundId":"%s","completedAt":"%s","items":%s}
                """.formatted(id, id, key, body.path("completedAt").asString(), body.path("items"));
        ERP_REFUNDS.put(id, result);
        respond(request, loseRefundResponse ? 503 : 201, loseRefundResponse ? "{}" : result);
    }

    private static String integratedReturn(tools.jackson.databind.JsonNode body) {
        var reference = body.path("externalReturnId").asString();
        var line = body.path("items").get(0);
        var quantity = line.path("quantity").asInt();
        String phase = ERP_REFUNDS.containsKey("RET-" + reference) ? "REFUNDED" : returnPhase;
        return """
                {"returnId":"RET-%s","externalReturnId":"%s","externalTransactionId":"%s","sourceSystem":"POS",
                "locationId":"STORE-SEOUL","status":"%s","requestedAt":"%s",
                "items":[{"externalItemId":"%s","requestedQuantity":%d,"normalQuantity":%d,"defectiveQuantity":0}]}
                """.formatted(reference, reference, body.path("externalTransactionId").asString(), phase,
                body.path("requestedAt").asString(), line.path("externalItemId").asString(), quantity,
                "REQUESTED".equals(phase) ? 0 : quantity);
    }

    private static void inventory(HttpExchange request) throws IOException {
        STOCK_CALLS.incrementAndGet();
        if (!"Bearer pos-inventory".equals(request.getRequestHeaders().getFirst("Authorization"))
                || !request.getRequestURI().getQuery().contains("locationId=STORE-SEOUL")) {
            respond(request, 403, "{}");
            return;
        }
        if (request.getRequestURI().getQuery().contains("skuId=UNREGISTERED")) {
            respond(request, STOCK_STATUS.get(), "{\"items\":[],\"page\":0,\"size\":2,\"hasNext\":false}");
            return;
        }
        respond(request, STOCK_STATUS.get(), """
                {"items":[{"skuId":"TS-NM","locationId":"%s","availableQuantity":4,"reservationAvailable":true}],
                "page":0,"size":2,"hasNext":false}
                """.formatted(stockLocation));
    }

    private static void respond(HttpExchange request, int status, String body) throws IOException {
        try (request) {
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            request.getResponseHeaders().set("Content-Type", "application/json");
            request.sendResponseHeaders(status, bytes.length);
            request.getResponseBody().write(bytes);
        }
    }

    @RestController
    static class StoreProbe {
        // 권한 검사에 실패하면 매장 데이터에 해당하는 핸들러가 실행되지 않았는지 확인한다.
        @GetMapping(STORE_WORK)
        String readStore() {
            EXECUTIONS.incrementAndGet();
            return "allowed";
        }
    }
}
