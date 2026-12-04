package com.soloerp.erp;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ErpApplicationTests.PermissionProbe.class)
class ErpApplicationTests {
    private static final String SESSION_COOKIE = "SOLOERP_ERP_SESSION";
    private static final String SESSION_PATH = "/api/v1/auth/session";
    private static final String PERMISSION_PATH = "/api/v1/test/staff-access";
    // 비밀번호 길이 상한인 128자를 채우고 한글을 섞어 문자 길이와 바이트 길이의 차이를 검증한다.
    private static final String PASSWORD = UUID.randomUUID() + "비".repeat(92);

    @Container
    static final MySQLContainer mysql = new MySQLContainer("mysql:8.4").withDatabaseName("erp_auth_test");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper json;

    // 테스트 데이터는 Flyway로 초기화한 전용 MySQL 컨테이너에만 저장한다.
    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        // 임의 포트의 HTTP 서버에서 세션 쿠키를 주고받도록 Secure 옵션을 끈다.
        registry.add("server.servlet.session.cookie.secure", () -> false);
    }

    @BeforeAll
    static void createStaff(@Autowired JdbcClient jdbc, @Autowired PasswordEncoder passwords) {
        jdbc.sql("INSERT INTO location (id, code, name, type) VALUES (10, 'HQ', '본사', 'OFFICE')").update();
        jdbc.sql("""
                INSERT INTO employee (id, code, name, employment_status, location_id) VALUES
                    (101, 'EMP-1', '본사 담당자', 'ACTIVE', 10),
                    (102, 'EMP-2', '매장 직원', 'ACTIVE', NULL),
                    (103, 'EMP-3', '퇴사 직원', 'INACTIVE', NULL),
                    (104, 'EMP-4', '비활성 계정', 'ACTIVE', NULL),
                    (105, 'EMP-5', '권한 없는 담당자', 'ACTIVE', 10)
                """).update();
        jdbc.sql("""
                INSERT INTO user_account (employee_id, login_id, password_hash, active) VALUES
                    (101, 'hq-reader', :hash, 1), (102, 'staff', :hash, 1),
                    (103, 'former-staff', :hash, 1), (104, 'disabled', :hash, 0),
                    (105, 'hq-intern', :hash, 1)
                """).param("hash", passwords.encode(PASSWORD)).update();
        jdbc.sql("""
                INSERT INTO `role` (id, code, name) VALUES
                    (11, 'HQ_READ', '본사 조회'), (12, 'STAFF_READ', '직원 조회')
                """).update();
        jdbc.sql("INSERT INTO permission (id, code, name) VALUES (21, 'staff:read', '직원 조회')").update();
        // 본사 담당자는 두 조건을 모두 충족하고, 매장 직원과 인턴은 각각 한 조건만 충족한다.
        jdbc.sql("INSERT INTO employee_role (employee_id, role_id) VALUES (101, 11), (101, 12), (102, 12), (105, 11)")
                .update();
        jdbc.sql("INSERT INTO role_permission (role_id, permission_id) VALUES (12, 21)").update();
    }

    // 로그인 전후 세션을 구분하고, 로그아웃 뒤 쿠키와 서버 세션이 모두 만료되는지 확인한다.
    @Test
    void rotatesSessionAndCsrfOnLoginAndInvalidatesSessionOnLogout() throws Exception {
        try (var browser = new Browser(); var replay = HttpClient.newHttpClient()) {
            var firstCsrf = csrf(browser);
            var guestId = browser.sessionId();
            var loggedIn = login(browser, firstCsrf, "hq-reader", PASSWORD);
            assertThat(loggedIn.statusCode()).isEqualTo(200);
            var session = body(loggedIn);
            assertThat(session.path("employeeId").asText()).isEqualTo("101");
            assertThat(session.path("displayName").asText()).isEqualTo("본사 담당자");
            assertThat(session.path("roles").get(0).asText()).isEqualTo("HQ_READ");
            assertThat(session.path("locationIds").get(0).asText()).isEqualTo("HQ");
            assertThat(loggedIn.body()).doesNotContain("password");
            assertThat(loggedIn.headers().allValues("Set-Cookie")).anySatisfy(cookie ->
                    assertThat(cookie).startsWith(SESSION_COOKIE + "=")
                            .contains("HttpOnly", "SameSite=Lax").doesNotContain("Domain="));
            var staffId = browser.sessionId();
            assertThat(staffId).isNotEqualTo(guestId);
            assertError(replaySession(replay, guestId), 401, "UNAUTHENTICATED");
            var current = browser.send("GET", SESSION_PATH, null, null);
            assertThat(current.statusCode()).isEqualTo(200);
            assertThat(body(current)).isEqualTo(session);

            // 로그인 전에 받은 CSRF 토큰은 새 세션에서 거절되고 재발급한 토큰만 통과해야 한다.
            assertError(browser.send("DELETE", SESSION_PATH, firstCsrf, null), 403, "CSRF_INVALID");
            var loggedOut = browser.send("DELETE", SESSION_PATH, csrf(browser), null);
            assertThat(loggedOut.statusCode()).isEqualTo(204);
            assertThat(loggedOut.headers().allValues("Set-Cookie")).anySatisfy(cookie -> {
                assertThat(cookie).startsWith(SESSION_COOKIE + "=;");
                assertThat(HttpCookie.parse(cookie)).singleElement().satisfies(expired ->
                        assertThat(expired.hasExpired()).isTrue());
            });
            assertError(browser.send("GET", SESSION_PATH, null, null), 401, "UNAUTHENTICATED");
            // 만료된 쿠키를 강제로 다시 보내 서버에서도 세션이 무효화됐는지 확인한다.
            assertError(replaySession(replay, staffId), 401, "UNAUTHENTICATED");
        }
    }

    // 틀린 비밀번호, 존재하지 않는 계정, 퇴사 직원, 비활성 계정에 동일한 401을 반환하는지 확인한다.
    @Test
    void rejectsWrongPasswordUnknownAccountAndInactiveStaff() throws Exception {
        try (var browser = new Browser()) {
            var token = csrf(browser);
            assertError(login(browser, token, "staff", "incorrect"), 401, "UNAUTHENTICATED");
            for (var loginId : new String[]{"absent", "former-staff", "disabled"}) {
                assertError(login(browser, token, loginId, PASSWORD), 401, "UNAUTHENTICATED");
            }
            assertError(browser.send("GET", SESSION_PATH, null, null), 401, "UNAUTHENTICATED");
        }
    }

    // CSRF 오류는 403, 입력 형식과 길이 위반은 400으로 구분되는지 확인한다.
    @Test
    void rejectsMissingOrInvalidCsrfAndReportsInvalidInput() throws Exception {
        try (var browser = new Browser()) {
            assertError(login(browser, null, "hq-reader", PASSWORD), 403, "CSRF_INVALID");
            var token = csrf(browser);
            assertError(login(browser, "invalid", "hq-reader", PASSWORD), 403, "CSRF_INVALID");
            var invalidFields = login(browser, token, "", "x".repeat(129));
            assertError(invalidFields, 400, "VALIDATION_FAILED");
            assertThat(body(invalidFields).path("fieldErrors").size()).isEqualTo(2);
            assertError(browser.send("POST", SESSION_PATH + "s", token,
                    "{\"loginId\":\"hq-reader\",\"password\":\"ignored\",\"extra\":true}"),
                    400, "VALIDATION_FAILED");
        }
    }

    // 역할과 세부 권한을 모두 갖춘 직원만 보호된 메서드를 호출할 수 있는지 확인한다.
    @Test
    void enforcesBothRoleAndPermissionOnProtectedMethods() throws Exception {
        try (var reader = new Browser(); var staff = new Browser(); var intern = new Browser()) {
            assertError(reader.send("GET", PERMISSION_PATH, null, null), 401, "UNAUTHENTICATED");
            // 보호된 API와 함께 공개 상태 확인 및 OpenAPI 경로도 점검한다.
            assertThat(reader.send("GET", "/actuator/health", null, null).statusCode()).isEqualTo(200);
            assertThat(reader.send("GET", "/v3/api-docs", null, null).statusCode()).isEqualTo(200);
            assertThat(login(reader, csrf(reader), "hq-reader", PASSWORD).statusCode()).isEqualTo(200);
            assertThat(reader.send("GET", PERMISSION_PATH, null, null).statusCode()).isEqualTo(200);
            assertThat(login(staff, csrf(staff), "staff", PASSWORD).statusCode()).isEqualTo(200);
            assertError(staff.send("GET", PERMISSION_PATH, null, null), 403, "FORBIDDEN");
            assertThat(login(intern, csrf(intern), "hq-intern", PASSWORD).statusCode()).isEqualTo(200);
            assertError(intern.send("GET", PERMISSION_PATH, null, null), 403, "FORBIDDEN");
        }
    }

    private HttpResponse<String> replaySession(HttpClient client, String sessionId) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(SESSION_PATH))
                        .header("Cookie", SESSION_COOKIE + "=" + sessionId).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String csrf(Browser browser) throws Exception {
        var response = browser.send("GET", "/api/v1/auth/csrf", null, null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(value ->
                assertThat(value).contains("no-store"));
        var token = body(response).path("token").asText();
        assertThat(token).matches("[A-Za-z0-9_-]{1,64}");
        return token;
    }

    private HttpResponse<String> login(Browser browser, String csrf, String loginId, String password) throws Exception {
        return browser.send("POST", SESSION_PATH + "s", csrf,
                json.writeValueAsString(Map.of("loginId", loginId, "password", password)));
    }

    private void assertError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        var error = body(response);
        assertThat(error.path("code").asText()).isEqualTo(code);
        assertThat(response.headers().firstValue("X-Trace-Id")).contains(error.path("traceId").asText());
        assertThat(response.body()).doesNotContain(PASSWORD);
    }

    private JsonNode body(HttpResponse<String> response) {
        return json.readTree(response.body());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private final class Browser implements AutoCloseable {
        private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

        HttpResponse<String> send(String verb, String path, String csrf, String body) throws Exception {
            var request = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(15));
            if (csrf != null) {
                request.header("X-CSRF-Token", csrf);
            }
            var publisher = HttpRequest.BodyPublishers.noBody();
            if (body != null) {
                request.header("Content-Type", "application/json");
                publisher = HttpRequest.BodyPublishers.ofString(body);
            }
            return client.send(request.method(verb, publisher).build(), HttpResponse.BodyHandlers.ofString());
        }

        String sessionId() {
            return cookies.getCookieStore().getCookies().stream()
                    .filter(cookie -> SESSION_COOKIE.equals(cookie.getName()))
                    .findFirst().orElseThrow().getValue();
        }

        @Override
        public void close() {
            client.close();
        }
    }

    // 테스트 컨텍스트에만 등록해 실제 HTTP 요청에서 메서드 권한 검사를 확인한다.
    @RestController
    static class PermissionProbe {
        @GetMapping(PERMISSION_PATH)
        @PreAuthorize("hasRole('HQ_READ') and hasAuthority('PERMISSION_staff:read')")
        public Map<String, Boolean> access() {
            return Map.of("allowed", true);
        }
    }
}
