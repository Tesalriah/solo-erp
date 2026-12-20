package com.soloerp.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.CookieManager;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
@EnabledIfEnvironmentVariable(named = "SOLOERP_ERP_SMOKE_JAR", matches = ".+")
class PosErpSmokeTests {
    private static final String STAFF = "fixture-staff";
    private static final String SECRET = UUID.randomUUID().toString();
    private static final Pattern SERVER_PORT = Pattern.compile("Tomcat started on port ([0-9]+)");
    private final JsonMapper json = new JsonMapper();
    private final List<Process> processes = new ArrayList<>();
    private MySQLContainer shopDatabase;
    private ErpResponseLoss erpLink;

    @TempDir
    Path tmp;

    @Container
    static final MySQLContainer ERP_DB = new MySQLContainer("mysql:8.4").withDatabaseName("erp_e2e");

    @Container
    static final MySQLContainer POS_DB = new MySQLContainer("mysql:8.4").withDatabaseName("pos_e2e");

    @AfterEach
    void stopServices() throws InterruptedException {
        try {
            for (var process : processes.reversed()) {
                stopProcess(process);
            }
        } finally {
            if (erpLink != null) {
                erpLink.close();
            }
            if (shopDatabase != null) {
                shopDatabase.stop();
            }
        }
    }

    private static void stopProcess(Process process) throws InterruptedException {
        process.destroy();
        if (!process.waitFor(8, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            assertTrue(process.waitFor(8, TimeUnit.SECONDS), "테스트에서 실행한 JVM 종료");
        }
    }

    // 실제 ERP·POS, 독립 MySQL 두 개, OAuth2·세션·CSRF를 거쳐 재고·매출·검수 원장을 함께 검증한다.
    @Test
    void sellsAndInspectsAPartialReturnAcrossRealServices() throws Exception {
        var key = KeyPairGenerator.getInstance("RSA");
        key.initialize(2048);
        String privateKey = Base64.getEncoder().encodeToString(key.generateKeyPair().getPrivate().getEncoded());
        var erpConfig = Map.of(
                "SPRING_PROFILES_ACTIVE", "local-employee-bootstrap", "ERP_BOOTSTRAP_LOGIN_ID", "fixture-admin",
                "ERP_BOOTSTRAP_PASSWORD", SECRET, "ERP_INTEGRATION_JWT_ISSUER", "https://erp.smoke.invalid",
                "ERP_INTEGRATION_JWT_PRIVATE_KEY", privateKey, "ERP_SESSION_COOKIE_SECURE", "false");
        var erp = start("erp", Path.of(System.getenv("SOLOERP_ERP_SMOKE_JAR")), ERP_DB, erpConfig);
        var erpDb = jdbc(ERP_DB);
        var hash = erpDb.sql("SELECT password_hash FROM user_account WHERE login_id='fixture-admin'").query(String.class).single();
        seedErp(erpDb, hash);
        erpLink = new ErpResponseLoss(erp.base());
        var posConfig = Map.of(
                "SPRING_PROFILES_ACTIVE", "", "ERP_API_URL", erpLink.address().toString(), "ERP_POS_CLIENT_ID", "smoke-pos",
                "ERP_POS_CLIENT_SECRET", SECRET, "POS_SESSION_COOKIE_SECURE", "false");
        var pos = start("pos", Path.of("build/libs/app.jar"), POS_DB, posConfig);
        var posDb = jdbc(POS_DB);
        seedPos(posDb, hash);
        var posCsrf = login(pos);
        var erpCsrf = login(erp);

        var products = call(pos, "GET", "/api/v1/products?barcode=9900000000011", 200, null, null, null);
        assertEquals("TS-SMOKE", products.path("items").get(0).path("skus").get(0).path("skuId").asString());
        assertEquals(15, call(pos, "GET", "/api/v1/inventories/TS-SMOKE", 200, null, null, null)
                .path("availableQuantity").asInt());
        var sale = call(pos, "POST", "/api/v1/sales", 201, posCsrf, "sale-key", """
                {"clientSaleId":"SMOKE-SALE","terminalId":"SMOKE-TERMINAL","items":[{"skuId":"TS-SMOKE","quantity":2}]}
                """);
        String salePath = "/api/v1/sales/" + sale.path("saleId").asString();
        assertEquals(List.of(15, 2, 0), stock(erpDb, "SMOKE-STORE"));
        String paymentPath = salePath + "/payments";
        String paymentRequest = """
                {"clientPaymentId":"SMOKE-PAYMENT"}
                """;
        var paid = call(pos, "POST", paymentPath, 201, posCsrf, "pay-key", paymentRequest);

        // ERP 커밋은 성공했지만 POS는 확정 응답을 받지 못해 영수증을 보류한다.
        assertEquals(201, erpLink.lostStatus.get());
        assertEquals("PENDING_ERP", call(pos, "GET", salePath, 200, null, null, null).path("status").asString());
        assertEquals("STATE_CONFLICT", call(pos, "GET", salePath + "/receipt", 409, null, null, null).path("code").asString());
        assertEquals(List.of(13, 0, 0), stock(erpDb, "SMOKE-STORE"));

        // POS 실제 재시도 스케줄러는 기존 거래를 조회해 영수증을 복원한다.
        awaitCompletedSale(posDb, "SMOKE-SALE");
        assertEquals(1, erpLink.lookups.get());
        assertEquals(paid, call(pos, "POST", paymentPath, 201, posCsrf, "pay-key", paymentRequest));
        assertEquals(1, erpLink.confirmations.get());
        assertEquals(1, posDb.sql("SELECT COUNT(*) FROM payment").query(Integer.class).single());
        assertEquals(1, erpDb.sql("SELECT COUNT(*) FROM inventory_history WHERE event_type='POS_SALE_CONSUMED'")
                .query(Integer.class).single());
        var receipt = call(pos, "GET", salePath + "/receipt", 200, null, null, null);
        assertEquals("40000", receipt.path("paidAmount").asString());
        assertEquals(List.of(13, 0, 0), stock(erpDb, "SMOKE-STORE"));
        assertEquals(List.of(21, 0, 0), stock(erpDb, "SMOKE-OTHER"));
        assertEquals(1, erpDb.sql("""
                SELECT COUNT(*) FROM sales WHERE source_system='POS' AND external_transaction_id='SMOKE-SALE'
                AND recognized_at IS NOT NULL
                """).query(Integer.class).single());
        assertEquals("CONSUMED", erpDb.sql("""
                SELECT status FROM inventory_reservation WHERE source_system='POS' AND external_transaction_id='SMOKE-SALE'
                """).query(String.class).single());
        assertEquals("COMPLETED", posDb.sql("SELECT status FROM sales WHERE external_transaction_id='SMOKE-SALE'")
                .query(String.class).single());

        var returned = call(pos, "POST", salePath + "/returns", 201, posCsrf, "return-key", """
                {"clientReturnId":"SMOKE-RETURN","items":[{"externalItemId":"LINE-1","quantity":1}]}
                """);
        assertEquals("REQUESTED", returned.path("status").asString());
        assertEquals(List.of(13, 0, 0), stock(erpDb, "SMOKE-STORE"));
        String erpReturn = posDb.sql("SELECT erp_return_reference FROM sales_return WHERE return_reference='SMOKE-RETURN'")
                .query(String.class).single();
        call(erp, "POST", "/api/v1/admin/returns/" + erpReturn + "/inspections", 200, erpCsrf, "inspect-key", """
                {"items":[{"externalItemId":"LINE-1","normalQuantity":0,"defectiveQuantity":1}]}
                """);
        // 실제 POS 배경 작업이 검수부터 환불 ERP 반영까지 처리할 때까지 기다린다.
        awaitConfirmedRefund(posDb);
        var inspected = call(pos, "GET", salePath + "/returns/" + returned.path("returnId").asString(),
                200, null, null, null);
        assertEquals("REFUNDED", inspected.path("status").asString());
        assertEquals("SUCCEEDED", inspected.path("refundIntegrationStatus").asString());
        assertEquals("20000", inspected.path("refundedAmount").asString());
        assertEquals(1, posDb.sql("SELECT COUNT(*) FROM refund WHERE purpose='PARTIAL_RETURN' AND erp_refund_reference IS NOT NULL")
                .query(Integer.class).single());
        assertEquals(1, erpDb.sql("SELECT COUNT(*) FROM sales_return_refund WHERE source_system='POS'")
                .query(Integer.class).single());
        assertEquals(1, inspected.path("items").get(0).path("defectiveQuantity").asInt());
        assertEquals(List.of(13, 0, 1), stock(erpDb, "SMOKE-STORE"));
        assertEquals(List.of(21, 0, 0), stock(erpDb, "SMOKE-OTHER"));
        assertEquals(1, erpDb.sql("""
                SELECT COUNT(*) FROM inventory_history WHERE reference_id=:reference AND event_type='RETURN_INSPECT'
                """).param("reference", erpReturn).query(Integer.class).single());
        assertEquals(1, posDb.sql("SELECT defective_quantity FROM sales_return_item").query(Integer.class).single());

        var restartedPos = verifiesPendingSaleAfterRestart(pos, posCsrf, posConfig, posDb, erpDb);
        var restartedErp = verifiesNewSalesAfterErpRecovery(erp, restartedPos, erpConfig, posDb, erpDb);

        String shopJar = System.getenv("SOLOERP_SHOP_SMOKE_JAR");
        if (shopJar != null && !shopJar.isBlank()) {
            verifyShopCatalog(restartedErp, erpDb, hash, Path.of(shopJar), products.path("items").get(0));
        }
    }

    private static void awaitConfirmedRefund(JdbcClient posDb) throws InterruptedException {
        for (int attempt = 0; attempt < 45; attempt++) {
            var state = posDb.sql("SELECT refund_integration_status FROM sales_return WHERE return_reference='SMOKE-RETURN'")
                    .query((row, index) -> row.getString(1)).list();
            if (state.size() == 1 && "SUCCEEDED".equals(state.getFirst())) {
                return;
            }
            Thread.sleep(1000);
        }
        throw new AssertionError("POS 부분 환불의 ERP 연동이 완료되지 않았습니다.");
    }

    // ERP 판매 확정 경로가 잠시 중단돼도 새 POS 프로세스가 같은 DB의 전송 대기 건을 이어받는다.
    private Site verifiesPendingSaleAfterRestart(Site pos, String csrf, Map<String, String> config,
                                                 JdbcClient posDb, JdbcClient erpDb) throws Exception {
        var sale = call(pos, "POST", "/api/v1/sales", 201, csrf, "restart-sale-key", """
                {"clientSaleId":"SMOKE-RESTART","terminalId":"SMOKE-TERMINAL","items":[{"skuId":"TS-SMOKE","quantity":1}]}
                """);
        String salePath = "/api/v1/sales/" + sale.path("saleId").asString();
        int priorLookups = erpLink.lookups.get();
        int priorConfirmations = erpLink.confirmations.get();
        erpLink.confirmationUnavailable.set(true);
        call(pos, "POST", salePath + "/payments", 201, csrf, "restart-pay-key", """
                {"clientPaymentId":"SMOKE-RESTART-PAYMENT"}
                """);
        stopProcess(pos.process());
        assertEquals("RETRY_PENDING", posDb.sql("""
                SELECT status FROM integration_outbox WHERE external_transaction_id='SMOKE-RESTART'
                """).query(String.class).single());
        assertEquals("PENDING_ERP", saleStatus(posDb, "SMOKE-RESTART"));
        assertEquals(0, erpDb.sql("""
                SELECT COUNT(*) FROM sales WHERE source_system='POS' AND external_transaction_id='SMOKE-RESTART'
                """).query(Integer.class).single());
        assertEquals(List.of(13, 1, 1), stock(erpDb, "SMOKE-STORE"));

        erpLink.confirmationUnavailable.set(false);
        var restarted = start("pos-restarted", Path.of("build/libs/app.jar"), POS_DB, config);
        awaitCompletedSale(posDb, "SMOKE-RESTART");
        login(restarted);
        var receipt = call(restarted, "GET", salePath + "/receipt", 200, null, null, null);
        assertEquals("20000", receipt.path("paidAmount").asString());
        assertEquals(priorLookups + 1, erpLink.lookups.get());
        assertEquals(priorConfirmations + 1, erpLink.confirmations.get());
        assertEquals("SUCCEEDED", posDb.sql("""
                SELECT status FROM integration_outbox WHERE external_transaction_id='SMOKE-RESTART'
                """).query(String.class).single());
        assertEquals(1, posDb.sql("""
                SELECT COUNT(*) FROM payment p JOIN sales s ON p.sales_id=s.id
                WHERE s.external_transaction_id='SMOKE-RESTART'
                """).query(Integer.class).single());
        assertEquals(1, erpDb.sql("""
                SELECT COUNT(*) FROM sales WHERE source_system='POS' AND external_transaction_id='SMOKE-RESTART'
                AND recognized_at IS NOT NULL
                """).query(Integer.class).single());
        assertEquals(List.of(12, 0, 1), stock(erpDb, "SMOKE-STORE"));
        assertEquals(2, erpDb.sql("SELECT COUNT(*) FROM inventory_history WHERE event_type='POS_SALE_CONSUMED'")
                .query(Integer.class).single());
        return restarted;
    }

    // ERP 프로세스가 실제로 종료되면 POS는 매장 권한을 확인할 수 없어 신규 판매를 보류한다.
    private Site verifiesNewSalesAfterErpRecovery(Site erp, Site pos, Map<String, String> config,
                                                  JdbcClient posDb, JdbcClient erpDb) throws Exception {
        var path = "/api/v1/sales";
        String csrf = call(pos, "GET", "/api/v1/auth/csrf", 200, null, null, null).path("token").asString();
        String request = """
                {"clientSaleId":"SMOKE-ERP-DOWN","terminalId":"SMOKE-TERMINAL","items":[{"skuId":"TS-SMOKE","quantity":1}]}
                """;
        stopProcess(erp.process());
        assertEquals("ERP_UNAVAILABLE", call(pos, "POST", path, 503, csrf, "erp-down-key", request)
                .path("code").asString());
        assertEquals(List.of(12, 0, 1), stock(erpDb, "SMOKE-STORE"));
        assertEquals(0, posDb.sql("SELECT COUNT(*) FROM sales WHERE external_transaction_id='SMOKE-ERP-DOWN'")
                .query(Integer.class).single());
        assertEquals(0, erpDb.sql("SELECT COUNT(*) FROM sales WHERE external_transaction_id='SMOKE-ERP-DOWN'")
                .query(Integer.class).single());

        var recovered = start("erp-restarted", Path.of(System.getenv("SOLOERP_ERP_SMOKE_JAR")), ERP_DB, config);
        erpLink.erp = recovered.base();
        var sale = call(pos, "POST", path, 201, csrf, "erp-down-key", request);
        String salePath = path + "/" + sale.path("saleId").asString();
        assertEquals(List.of(12, 1, 1), stock(erpDb, "SMOKE-STORE"));
        call(pos, "POST", salePath + "/payments", 201, csrf, "erp-down-pay-key", """
                {"clientPaymentId":"SMOKE-ERP-DOWN-PAY"}
                """);
        var receipt = call(pos, "GET", salePath + "/receipt", 200, null, null, null);
        assertEquals("20000", receipt.path("paidAmount").asString());
        assertEquals(List.of(11, 0, 1), stock(erpDb, "SMOKE-STORE"));
        assertEquals(List.of(21, 0, 0), stock(erpDb, "SMOKE-OTHER"));
        assertEquals(1, erpDb.sql("""
                SELECT COUNT(*) FROM sales WHERE source_system='POS' AND external_transaction_id='SMOKE-ERP-DOWN'
                AND recognized_at IS NOT NULL
                """).query(Integer.class).single());
        return recovered;
    }

    private static void awaitCompletedSale(JdbcClient db, String transaction) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
        String status = saleStatus(db, transaction);
        while (!"COMPLETED".equals(status) && System.nanoTime() < deadline) {
            Thread.sleep(150);
            status = saleStatus(db, transaction);
        }
        assertEquals("COMPLETED", status, "판매 상태 " + transaction);
    }

    private static String saleStatus(JdbcClient db, String transaction) {
        return db.sql("SELECT status FROM sales WHERE external_transaction_id=:transaction")
                .param("transaction", transaction).query(String.class).single();
    }

    // Shop도 같은 ERP에 실서비스 토큰으로 연결하고 현재 판매 상태에 따라 공개 응답이 바뀌는지 확인한다.
    private void verifyShopCatalog(Site erp, JdbcClient erpDb, String hash, Path jar, JsonNode posProduct) throws Exception {
        erpDb.sql("""
                INSERT INTO integration_client (client_id,secret_hash,source_system) VALUES ('smoke-shop',:hash,'SHOP')
                """).param("hash", hash).update();
        erpDb.sql("""
                INSERT INTO integration_client_scope (integration_client_id,scope)
                SELECT id,'catalog:read' FROM integration_client WHERE client_id='smoke-shop'
                """).update();

        shopDatabase = new MySQLContainer("mysql:8.4").withDatabaseName("shop_e2e");
        shopDatabase.start();
        var shop = start("shop", jar, shopDatabase, Map.of(
                "SPRING_PROFILES_ACTIVE", "", "ERP_API_URL", erp.base().toString(),
                "ERP_SHOP_CLIENT_ID", "smoke-shop", "ERP_SHOP_CLIENT_SECRET", SECRET));

        String category = posProduct.path("categoryId").asString();
        String id = posProduct.path("productId").asString();
        String listPath = "/api/v1/products?categoryId=" + category + "&q=TS-SMOKE";
        String itemPath = "/api/v1/products/" + id;
        var shopList = call(shop, "GET", listPath, 200, null, null, null);
        assertEquals(1, shopList.path("items").size());
        assertEquals(posProduct, shopList.path("items").get(0));
        assertEquals(posProduct, call(shop, "GET", itemPath, 200, null, null, null));
        assertEquals("20000", posProduct.path("skus").get(0).path("basePrice").asString());

        assertEquals(1, erpDb.sql("UPDATE product SET active=FALSE WHERE id=:id").param("id", Long.parseLong(id)).update());
        assertEquals(0, call(shop, "GET", listPath, 200, null, null, null).path("items").size());
        assertEquals("NOT_FOUND", call(shop, "GET", itemPath, 404, null, null, null).path("code").asString());
    }

    // 실제 ERP의 첫 판매 확정 응답만 전달하지 않는 로컬 테스트 중계다.
    private static final class ErpResponseLoss implements AutoCloseable {
        private static final String SALES = "/api/v1/sales";
        private static final List<String> REQUEST_HEADERS = List.of("Authorization", "Content-Type", "Accept", "Idempotency-Key");
        private static final List<String> RESPONSE_HEADERS = List.of("Content-Type", "X-Trace-Id");
        private final HttpClient client = HttpClient.newHttpClient();
        private final HttpServer server;
        private volatile URI erp;
        private final AtomicInteger confirmations = new AtomicInteger();
        private final AtomicInteger lookups = new AtomicInteger();
        private final AtomicInteger lostStatus = new AtomicInteger();
        private final AtomicBoolean confirmationUnavailable = new AtomicBoolean();

        ErpResponseLoss(URI erp) throws IOException {
            this.erp = erp;
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::forward);
            server.start();
        }

        URI address() {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        }

        private void forward(HttpExchange exchange) throws IOException {
            try (exchange) {
                var incoming = exchange.getRequestURI();
                String method = exchange.getRequestMethod();
                boolean confirm = SALES.equals(incoming.getPath()) && "POST".equals(method);
                boolean lookup = SALES.equals(incoming.getPath()) && "GET".equals(method);
                byte[] body = exchange.getRequestBody().readAllBytes();
                if (confirm && confirmationUnavailable.get()) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                var request = HttpRequest.newBuilder(URI.create(erp.toString() + incoming.toASCIIString()))
                        .timeout(Duration.ofSeconds(10)).method(method, body.length == 0
                                ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
                for (String name : REQUEST_HEADERS) {
                    for (String value : exchange.getRequestHeaders().getOrDefault(name, List.of())) {
                        request.header(name, value);
                    }
                }
                var response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
                if (confirm && confirmations.incrementAndGet() == 1 && response.statusCode() == 201) {
                    lostStatus.set(response.statusCode());
                    return;
                }
                if (lookup) {
                    lookups.incrementAndGet();
                }
                for (String name : RESPONSE_HEADERS) {
                    response.headers().firstValue(name).ifPresent(value -> exchange.getResponseHeaders().set(name, value));
                }
                exchange.sendResponseHeaders(response.statusCode(), response.body().length == 0 ? -1 : response.body().length);
                exchange.getResponseBody().write(response.body());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public void close() {
            server.stop(0);
            client.close();
        }
    }

    private Site start(String name, Path jar, MySQLContainer database, Map<String, String> config) throws Exception {
        var file = jar.toAbsolutePath();
        assertTrue(Files.isRegularFile(file), "실행 JAR " + file);
        var log = tmp.resolve(name + ".log");
        var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var builder = new ProcessBuilder(java, "-jar", file.toString()).directory(tmp.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile());
        var env = builder.environment();
        env.put("SERVER_PORT", "0");
        env.put("SERVER_ADDRESS", "127.0.0.1");
        env.put("SPRING_DATASOURCE_URL", utcUrl(database));
        env.put("SPRING_DATASOURCE_USERNAME", database.getUsername());
        env.put("SPRING_DATASOURCE_PASSWORD", database.getPassword());
        env.putAll(config);
        var process = builder.start();
        processes.add(process);
        var deadline = System.nanoTime() + Duration.ofSeconds(75).toNanos();
        while (System.nanoTime() < deadline && process.isAlive()) {
            var match = SERVER_PORT.matcher(Files.readString(log));
            if (match.find()) {
                var site = new Site(URI.create("http://127.0.0.1:" + match.group(1)),
                        HttpClient.newBuilder().cookieHandler(new CookieManager()).build(), process);
                // 로그 출력 직후에도 Actuator가 실제로 요청을 받는지 확인한다.
                var req = HttpRequest.newBuilder(site.base().resolve("/actuator/health")).timeout(Duration.ofSeconds(2)).build();
                try {
                    var health = site.client().send(req, HttpResponse.BodyHandlers.ofString());
                    if (health.statusCode() == 200) {
                        if ("erp".equals(name) && !jdbc(database).sql("""
                                SELECT EXISTS(SELECT 1 FROM user_account WHERE login_id='fixture-admin')
                                """).query(Boolean.class).single()) {
                            Thread.sleep(200);
                            continue;
                        }
                        return site;
                    }
                } catch (java.io.IOException starting) {
                    // 기동 중에는 짧게 기다렸다가 동일 헬스체크를 실행한다.
                }
            }
            Thread.sleep(200);
        }
        var diagnostics = Files.readAllLines(log).stream()
                .filter(line -> line.contains("ERROR") || line.contains("Exception:") || line.contains("required"))
                .limit(12).map(line -> line.replace(SECRET, "<redacted>")
                        .replace(database.getPassword(), "<redacted>"))
                .toList();
        throw new IllegalStateException(name + " 테스트 서비스 기동 실패 " + diagnostics);
    }

    private String login(Site site) throws Exception {
        var path = "/api/v1/auth/csrf";
        var token = call(site, "GET", path, 200, null, null, null).path("token").asString();
        call(site, "POST", "/api/v1/auth/sessions", 200, token, null,
                json.writeValueAsString(Map.of("loginId", STAFF, "password", SECRET)));
        return call(site, "GET", path, 200, null, null, null).path("token").asString();
    }

    private JsonNode call(Site site, String method, String path, int status, String csrf, String key, String body)
            throws Exception {
        var req = HttpRequest.newBuilder(site.base().resolve(path)).timeout(Duration.ofSeconds(30));
        if (csrf != null) {
            req.header("X-CSRF-Token", csrf);
        }
        if (key != null) {
            req.header("Idempotency-Key", key);
        }
        if (body != null) {
            req.header("Content-Type", "application/json");
        }
        var response = site.client().send(req.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), method + " " + path + " " + response.body());
        return json.readTree(response.body());
    }

    private static JdbcClient jdbc(MySQLContainer database) {
        return JdbcClient.create(new DriverManagerDataSource(utcUrl(database), database.getUsername(), database.getPassword()));
    }

    private static String utcUrl(MySQLContainer database) {
        String url = database.getJdbcUrl();
        return url + (url.contains("?") ? "&" : "?") + "connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true";
    }

    private static List<Integer> stock(JdbcClient erpDb, String place) {
        return erpDb.sql("""
                SELECT i.on_hand_quantity,i.reserved_quantity,i.defective_quantity FROM inventory i
                JOIN location l ON l.id=i.location_id JOIN product_variant v ON v.id=i.product_variant_id
                WHERE l.code=:place AND v.sku_code='TS-SMOKE'
                """).param("place", place).query((row, index) -> List.of(row.getInt(1), row.getInt(2), row.getInt(3))).single();
    }

    private static void seedErp(JdbcClient db, String hash) {
        db.sql("INSERT INTO location (code,name,type) VALUES ('SMOKE-STORE','검증 매장','STORE'),('SMOKE-OTHER','다른 매장','STORE')")
                .update();
        db.sql("""
                INSERT INTO employee (code,name,employment_status,location_id)
                SELECT 'SMOKE-STAFF','연동 검증 직원','ACTIVE',id FROM location WHERE code='SMOKE-STORE'
                """).update();
        db.sql("""
                INSERT INTO user_account (employee_id,login_id,password_hash)
                SELECT id,:login,:hash FROM employee WHERE code='SMOKE-STAFF'
                """).param("login", STAFF).param("hash", hash).update();
        db.sql("""
                INSERT INTO employee_role (employee_id,role_id)
                SELECT e.id,r.id FROM employee e CROSS JOIN `role` r WHERE e.code='SMOKE-STAFF' AND r.code='INVENTORY_OPERATOR'
                """).update();
        db.sql("INSERT INTO category (code,name) VALUES ('SMOKE-CATEGORY','연동 검증 분류')").update();
        db.sql("INSERT INTO product (name,category_id) SELECT '연동 검증 티셔츠',id FROM category WHERE code='SMOKE-CATEGORY'").update();
        db.sql("""
                INSERT INTO product_variant (product_id,sku_code,barcode,color,size,purchase_cost,base_price)
                SELECT id,'TS-SMOKE','9900000000011','네이비','M',12000,20000 FROM product WHERE name='연동 검증 티셔츠'
                """).update();
        db.sql("""
                INSERT INTO inventory (product_variant_id,location_id,on_hand_quantity)
                SELECT v.id,l.id,IF(l.code='SMOKE-STORE',15,21) FROM product_variant v CROSS JOIN location l
                WHERE v.sku_code='TS-SMOKE' AND l.code IN ('SMOKE-STORE','SMOKE-OTHER')
                """).update();
        db.sql("""
                INSERT INTO integration_client (client_id,secret_hash,source_system) VALUES ('smoke-pos',:hash,'POS')
                """).param("hash", hash).update();
        for (String scope : List.of("pos-staff:read", "catalog:read", "inventory:read", "reservations:write",
                "sales:write", "sales:read", "returns:write", "returns:read")) {
            db.sql("""
                    INSERT INTO integration_client_scope (integration_client_id,scope)
                    SELECT id,:scope FROM integration_client WHERE client_id='smoke-pos'
                    """).param("scope", scope).update();
        }
        db.sql("""
                INSERT INTO integration_client_location (integration_client_id,location_id)
                SELECT c.id,l.id FROM integration_client c CROSS JOIN location l
                WHERE c.client_id='smoke-pos' AND l.code='SMOKE-STORE'
                """).update();
    }

    private static void seedPos(JdbcClient db, String hash) {
        db.sql("INSERT INTO store (id,code,name,erp_location_code) VALUES (1,'SMOKE-STORE','검증 매장','SMOKE-STORE')").update();
        db.sql("INSERT INTO terminal (store_id,code) VALUES (1,'SMOKE-TERMINAL')").update();
        db.sql("INSERT INTO employee (id,erp_employee_code,store_id) VALUES (1,'SMOKE-STAFF',1)").update();
        db.sql("INSERT INTO user_account (employee_id,login_id,password_hash) VALUES (1,:login,:hash)")
                .param("login", STAFF).param("hash", hash).update();
    }

    private record Site(URI base, HttpClient client, Process process) {
    }
}
