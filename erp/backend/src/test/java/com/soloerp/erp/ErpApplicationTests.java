package com.soloerp.erp;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.soloerp.erp.employee.service.EmployeeAdministration;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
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
@ExtendWith(OutputCaptureExtension.class)
@ActiveProfiles("local-employee-bootstrap")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ErpApplicationTests.PermissionProbe.class)
class ErpApplicationTests {
    private static final String ADMIN_PATH = "/api/v1/admin/employees";
    private static final String ADMIN_LOGIN = "initial-erp-admin";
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

    @Autowired
    JdbcClient jdbc;

    @Autowired
    EmployeeAdministration employeeAdministration;

    // 테스트 데이터는 Flyway로 초기화한 전용 MySQL 컨테이너에만 저장한다.
    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        registry.add("ERP_BOOTSTRAP_LOGIN_ID", () -> ADMIN_LOGIN);
        registry.add("ERP_BOOTSTRAP_PASSWORD", () -> PASSWORD);
        // 임의 포트의 HTTP 서버에서 세션 쿠키를 주고받도록 Secure 옵션을 끈다.
        registry.add("server.servlet.session.cookie.secure", () -> false);
    }

    @BeforeAll
    static void createStaff(@Autowired JdbcClient jdbc, @Autowired PasswordEncoder passwords) {
        jdbc.sql("INSERT INTO location (id, code, name, type) VALUES (10, 'HQ', '본사', 'OFFICE')").update();
        jdbc.sql("INSERT INTO department (id, code, name) VALUES (20, 'HR', '인사')").update();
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

    // 최초 관리자 발급부터 새 사원 로그인까지 검증하고, 저장한 해시와 감사 이력을 확인한다.
    @Test
    void adminRegistersEmployeeIssuesAccountAndAssignsRole(CapturedOutput output) throws Exception {
        try (var admin = new Browser(); var staff = new Browser()) {
            var token = loginAdmin(admin);
            var employee = register(admin, token, "NEW-EMP-1");
            var id = employee.path("id").asText();
            assertThat(employee.path("departmentId").asText()).isEqualTo("20");
            assertThat(employee.path("locationId").asText()).isEqualTo("HQ");
            assertThat(employee.path("employmentStatus").asText()).isEqualTo("ACTIVE");
            assertThat(employee.path("roleIds").size()).isZero();

            var issuedPassword = UUID.randomUUID().toString();
            var account = write(admin, "POST", ADMIN_PATH + "/" + id + "/account", token,
                    Map.of("loginId", "new-employee", "password", issuedPassword));
            assertThat(account.statusCode()).isEqualTo(201);
            assertThat(body(account).path("employeeId").asText()).isEqualTo(id);
            assertThat(account.body()).doesNotContain("password", issuedPassword);
            assertThat(jdbc.sql("SELECT password_hash FROM user_account WHERE login_id = 'new-employee'")
                    .query(String.class).single()).isNotEmpty().isNotEqualTo(issuedPassword);

            var roles = write(admin, "PUT", ADMIN_PATH + "/" + id + "/roles", token, Map.of("roleIds", List.of("12")));
            assertThat(roles.statusCode()).isEqualTo(200);
            assertThat(body(roles).path("roleIds").get(0).asText()).isEqualTo("12");

            assertThat(login(staff, csrf(staff), "new-employee", issuedPassword).statusCode()).isEqualTo(200);
            var session = body(staff.send("GET", SESSION_PATH, null, null));
            assertThat(session.path("employeeId").asText()).isEqualTo(id);
            assertThat(session.path("roles").get(0).asText()).isEqualTo("STAFF_READ");
            assertThat(session.path("locationIds").get(0).asText()).isEqualTo("HQ");

            // 감사 레코드에는 응답 추적 ID와 대상만 남기고 자격증명은 남기지 않는다.
            assertThat(output.getAll()).doesNotContain(issuedPassword);
            var operations = jdbc.sql("SELECT operation FROM audit_log WHERE target_identifier = :id")
                    .param("id", id).query(String.class).list();
            assertThat(operations).containsExactlyInAnyOrder(
                    "EMPLOYEE_CREATE", "EMPLOYEE_ACCOUNT_CREATE", "EMPLOYEE_ROLES_SET");
            assertThat(jdbc.sql("SELECT trace_id FROM audit_log WHERE target_identifier = :id AND operation = 'EMPLOYEE_ACCOUNT_CREATE'")
                    .param("id", id).query(String.class).single())
                    .isEqualTo(account.headers().firstValue("X-Trace-Id").orElseThrow());
        }
    }

    // 중복 사번·계정과 잘못된 역할 변경을 거절하고, 기존 역할이 유지되는지 확인한다.
    @Test
    void rejectsDuplicatesAndDoesNotOverwriteRolesOnInvalidRequests() throws Exception {
        try (var admin = new Browser()) {
            var token = loginAdmin(admin);
            var id = register(admin, token, "DUP-EMP-1").path("id").asText();
            assertError(write(admin, "POST", ADMIN_PATH, token, Map.of("employeeCode", "DUP-EMP-1", "name", "중복")),
                    409, "DUPLICATE_RESOURCE");
            var path = ADMIN_PATH + "/" + id;
            assertError(write(admin, "POST", path + "/account", token, Map.of("loginId", "staff", "password", PASSWORD)),
                    409, "DUPLICATE_RESOURCE");
            assertThat(write(admin, "POST", path + "/account", token,
                    Map.of("loginId", "first-employee-account", "password", PASSWORD)).statusCode()).isEqualTo(201);
            assertError(write(admin, "POST", path + "/account", token,
                    Map.of("loginId", "second-employee-account", "password", PASSWORD)), 409, "DUPLICATE_RESOURCE");
            assertThat(write(admin, "PUT", path + "/roles", token, Map.of("roleIds", List.of("12"))).statusCode()).isEqualTo(200);
            assertError(write(admin, "PUT", path + "/roles", token, Map.of("roleIds", List.of("12", "12"))),
                    400, "VALIDATION_FAILED");
            assertError(write(admin, "PUT", path + "/roles", token, Map.of("roleIds", List.of("999999"))),
                    404, "NOT_FOUND");
            assertThat(jdbc.sql("SELECT role_id FROM employee_role WHERE employee_id = :id")
                    .param("id", Long.parseLong(id)).query(Long.class).list()).containsExactly(12L);
        }
    }

    // 일반 직원이 올바른 CSRF 토큰을 보내도 세 가지 관리자 변경 요청은 모두 거절된다.
    @Test
    void deniesStaffWithoutAdministratorRole() throws Exception {
        try (var staff = new Browser()) {
            assertThat(login(staff, csrf(staff), "staff", PASSWORD).statusCode()).isEqualTo(200);
            var token = csrf(staff);
            assertError(write(staff, "POST", ADMIN_PATH, token, Map.of("employeeCode", "DENIED", "name", "권한 확인")),
                    403, "FORBIDDEN");
            assertError(write(staff, "POST", ADMIN_PATH + "/101/account", token,
                    Map.of("loginId", "deny-account", "password", PASSWORD)), 403, "FORBIDDEN");
            assertError(write(staff, "PUT", ADMIN_PATH + "/101/roles", token, Map.of("roleIds", List.of("12"))),
                    403, "FORBIDDEN");
        }
    }

    // 관리자 역할을 회수하면 기존 로그인 세션에도 즉시 접근 제한이 적용된다.
    @Test
    void revokedAdministratorCannotKeepUsingAnExistingSession() throws Exception {
        try (var admin = new Browser(); var delegated = new Browser()) {
            var token = loginAdmin(admin);
            var id = register(admin, token, "DELEGATED-ADMIN").path("id").asText();
            var employeePath = ADMIN_PATH + "/" + id;
            assertThat(write(admin, "POST", employeePath + "/account", token,
                    Map.of("loginId", "delegated-admin", "password", PASSWORD)).statusCode()).isEqualTo(201);
            var adminRoleId = jdbc.sql("SELECT id FROM `role` WHERE code = 'HQ_ADMIN'").query(Long.class).single();
            assertThat(write(admin, "PUT", employeePath + "/roles", token,
                    Map.of("roleIds", List.of(adminRoleId.toString()))).statusCode()).isEqualTo(200);
            assertThat(login(delegated, csrf(delegated), "delegated-admin", PASSWORD).statusCode()).isEqualTo(200);
            var delegatedToken = csrf(delegated);
            var staffData = Map.of("employeeCode", "REVOKED-DENIAL", "name", "권한 회수 확인");

            assertThat(write(admin, "PUT", employeePath + "/roles", token, Map.of("roleIds", List.of())).statusCode())
                    .isEqualTo(200);
            assertError(write(delegated, "POST", ADMIN_PATH, delegatedToken, staffData), 403, "FORBIDDEN");
            assertThat(jdbc.sql("SELECT COUNT(*) FROM employee WHERE code = 'REVOKED-DENIAL'")
                    .query(Long.class).single()).isZero();
        }
    }

    // 최초 관리자 초기화를 반복해도 새 계정을 만들거나 기존 계정을 덮어쓰지 않는다.
    @Test
    void preparingTheInitialAdministratorAgainDoesNotIssueAnotherAccount() {
        employeeAdministration.prepareInitialAdmin("unneeded-admin", PASSWORD);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM user_account WHERE login_id = 'unneeded-admin'")
                .query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE operation = 'INITIAL_ADMIN_CREATE'")
                .query(Long.class).single()).isEqualTo(1L);
    }

    private String loginAdmin(Browser browser) throws Exception {
        assertThat(login(browser, csrf(browser), ADMIN_LOGIN, PASSWORD).statusCode()).isEqualTo(200);
        return csrf(browser);
    }

    private JsonNode register(Browser admin, String token, String employeeCode) throws Exception {
        var result = write(admin, "POST", ADMIN_PATH, token,
                Map.of("employeeCode", employeeCode, "name", "테스트 직원", "departmentId", "20", "locationId", "HQ"));
        assertThat(result.statusCode()).isEqualTo(201);
        return body(result);
    }

    private HttpResponse<String> write(Browser browser, String verb, String path, String token, Map<String, ?> fields)
            throws Exception {
        return browser.send(verb, path, token, json.writeValueAsString(fields));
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
