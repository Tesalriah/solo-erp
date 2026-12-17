package com.soloerp.erp;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

import com.soloerp.erp.employee.service.EmployeeAdministration;
import com.soloerp.erp.integrationauth.security.ServiceJwtTokens;
import com.soloerp.erp.reservation.service.ChannelReservations;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@ActiveProfiles("local-employee-bootstrap")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ErpApplicationTests.PermissionProbe.class)
class ErpApplicationTests {
    private static final String SERVICE_ISSUER = "https://erp.test.invalid";
    private static final KeyPair SERVICE_KEY = rsaKey();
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

    @Autowired
    ServiceJwtTokens serviceJwtTokens;

    @Autowired
    ChannelReservations reservations;

    // 테스트 데이터는 Flyway로 초기화한 전용 MySQL 컨테이너에만 저장한다.
    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        registry.add("erp.integration.jwt.issuer", () -> SERVICE_ISSUER);
        registry.add("erp.integration.jwt.private-key", () -> Base64.getEncoder().encodeToString(SERVICE_KEY.getPrivate().getEncoded()));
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

    // Swagger에 실제 카테고리·시즌 경로와 SKU 요청 계약이 표시되는지 확인한다.
    @Test
    void documentsCatalogRoutesAndSkuRequestInSwagger() throws Exception {
        try (var browser = new Browser()) {
            var result = browser.send("GET", "/v3/api-docs", null, null);
            assertThat(result.statusCode()).isEqualTo(200);
            var document = body(result);
            var paths = document.path("paths");
            assertThat(paths.path("/api/v1/admin/categories").path("post").isObject()).isTrue();
            assertThat(paths.path("/api/v1/admin/seasons/{id}").path("patch").isObject()).isTrue();
            var requestSchema = paths.path("/api/v1/admin/products/{productId}/skus").path("post")
                    .path("requestBody").path("content").path("application/json").path("schema").path("$ref");
            assertThat(requestSchema.asString()).endsWith("/SkuCreate");
            assertThat(document.path("components").path("schemas").path("SkuCreate").path("properties")
                    .path("basePrice").path("type").asString()).isEqualTo("string");
        }
    }

    // 카테고리·시즌의 등록과 상태 수정, 검색·정렬·페이지 경계가 명세와 일치하는지 확인한다.
    @Test
    void managesCatalogReferencesWithStablePages() throws Exception {
        try (var manager = new Browser()) {
            var access = catalogManager(manager, "CAT-PAGES");
            var category = "/api/v1/admin/categories";
            var season = "/api/v1/admin/seasons";
            var first = created(manager, category, access.token(), Map.of("code", "CAT-PAGE-B", "name", "B 분류"));
            var second = created(manager, category, access.token(), Map.of("code", "CAT-PAGE-A", "name", "A 분류"));
            var firstId = first.path("id").asText();
            var secondId = second.path("id").asText();
            var currentSeason = created(manager, season, access.token(), Map.of("code", "CAT-PAGE-S", "name", "여름"));
            var seasonPath = season + "/" + currentSeason.path("id").asText();

            var firstPage = readCatalog(manager, category + "?q=CAT-PAGE&size=1");
            assertThat(firstPage.path("items").get(0).path("id").asText()).isEqualTo(secondId);
            assertThat(firstPage.path("hasNext").asBoolean()).isTrue();
            assertThat(firstPage.path("page").asInt()).isZero();
            var secondPage = readCatalog(manager, category + "?q=CAT-PAGE&size=1&page=1");
            assertThat(secondPage.path("items").get(0).path("id").asText()).isEqualTo(firstId);
            assertThat(secondPage.path("hasNext").asBoolean()).isFalse();
            assertThat(readCatalog(manager, category + "?page=2147483647&size=100").path("items").size()).isZero();

            assertThat(write(manager, "PATCH", category + "/" + firstId, access.token(), Map.of("active", false))
                    .statusCode()).isEqualTo(200);
            var disabled = readCatalog(manager, category + "/" + firstId);
            assertThat(disabled.path("active").asBoolean()).isFalse();
            assertThat(disabled.path("code").asText()).isEqualTo("CAT-PAGE-B");
            assertThat(write(manager, "PATCH", seasonPath, access.token(), Map.of("name", "한여름"))
                    .statusCode()).isEqualTo(200);
            assertThat(readCatalog(manager, seasonPath).path("name").asText()).isEqualTo("한여름");
            assertThat(readCatalog(manager, season + "?q=CAT-PAGE").path("items").size()).isEqualTo(1);

            assertError(write(manager, "POST", category, access.token(), Map.of("code", "CAT-PAGE-A", "name", "중복")),
                    409, "DUPLICATE_RESOURCE");
            assertError(manager.send("GET", category + "?size=101", null, null), 400, "VALIDATION_FAILED");
            assertError(manager.send("GET", season + "/99999999", null, null), 404, "NOT_FOUND");
        }
    }

    // 보유·예약·가용 수량과 안전재고 경계, 로그인 이후 변경된 장소 접근 범위를 함께 확인한다.
    @Test
    void readsOnlyCurrentlyAssignedInventory() throws Exception {
        try (var admin = new Browser(); var operator = new Browser(); var staff = new Browser(); var anonymous = new Browser()) {
            var adminToken = loginAdmin(admin);
            var locationRoute = "/api/v1/admin/locations";
            created(admin, locationRoute, adminToken, Map.of("code", "INV-LOC-A", "name", "재고 검증 물류센터", "type", "WAREHOUSE"));
            created(admin, locationRoute, adminToken, Map.of("code", "INV-LOC-B", "name", "재고 검증 매장", "type", "STORE"));
            var employee = created(admin, ADMIN_PATH, adminToken,
                    Map.of("employeeCode", "INV-OPERATOR", "name", "재고 담당자", "locationId", "INV-LOC-A"));
            var employeeId = employee.path("id").asString();
            var employeePath = ADMIN_PATH + "/" + employeeId;
            assertThat(write(admin, "POST", employeePath + "/account", adminToken,
                    Map.of("loginId", "inventory-operator", "password", PASSWORD)).statusCode()).isEqualTo(201);
            var role = jdbc.sql("SELECT id FROM `role` WHERE code = 'INVENTORY_OPERATOR'").query(Long.class).single();
            assertThat(write(admin, "PUT", employeePath + "/roles", adminToken,
                    Map.of("roleIds", List.of(role.toString()))).statusCode()).isEqualTo(200);

            jdbc.sql("INSERT INTO category (code, name) VALUES ('INV-TEST-CAT','재고 검증 분류')").update();
            jdbc.sql("""
                    INSERT INTO product (name, category_id)
                    SELECT '재고 검증 상품', id FROM category WHERE code='INV-TEST-CAT'
                    """).update();
            jdbc.sql("""
                    INSERT INTO product_variant (product_id, sku_code, color, size, purchase_cost, base_price)
                    SELECT p.id, sku.code, '네이비', 'M', 1000, 2000 FROM product p
                        CROSS JOIN (SELECT 'INV-SKU-A' AS code UNION ALL SELECT 'INV-SKU-B') sku
                    WHERE p.name='재고 검증 상품'
                    """).update();
            jdbc.sql("""
                    INSERT INTO inventory (product_variant_id, location_id, on_hand_quantity, reserved_quantity,
                                           defective_quantity, safety_stock_quantity, reservation_on_hold)
                    SELECT v.id, l.id, 12, 4, 3, CASE WHEN v.sku_code='INV-SKU-A' THEN 9 ELSE 8 END,
                           v.sku_code='INV-SKU-A'
                    FROM product_variant v CROSS JOIN location l
                    WHERE v.sku_code IN ('INV-SKU-A','INV-SKU-B') AND l.code IN ('INV-LOC-A','INV-LOC-B')
                    """).update();

            var route = "/api/v1/admin/inventories";
            assertError(anonymous.send("GET", route, null, null), 401, "UNAUTHENTICATED");
            assertThat(login(staff, csrf(staff), "staff", PASSWORD).statusCode()).isEqualTo(200);
            assertError(staff.send("GET", route, null, null), 403, "FORBIDDEN");
            assertThat(login(operator, csrf(operator), "inventory-operator", PASSWORD).statusCode()).isEqualTo(200);
            var stock = readCatalog(operator, route + "/INV-LOC-A/INV-SKU-A");
            assertThat(stock.path("onHandQuantity").asInt()).isEqualTo(12);
            assertThat(stock.path("reservedQuantity").asInt()).isEqualTo(4);
            assertThat(stock.path("availableQuantity").asInt()).isEqualTo(8);
            assertThat(stock.path("defectiveQuantity").asInt()).isEqualTo(3);
            assertThat(stock.path("safetyStockQuantity").asInt()).isEqualTo(9);
            assertThat(stock.path("reservationOnHold").asBoolean()).isTrue();
            var below = readCatalog(operator, route + "?locationId=INV-LOC-A&lowStockOnly=true").path("items");
            assertThat(below.size()).isEqualTo(1);
            assertThat(below.get(0).path("skuId").asString()).isEqualTo("INV-SKU-A");
            assertThat(readCatalog(operator, route + "?skuId=INV-SKU-B").path("items").size()).isEqualTo(1);
            assertThat(readCatalog(operator, route + "?size=1").path("hasNext").asBoolean()).isTrue();
            assertThat(readCatalog(operator, route + "?size=1&page=1").path("items").get(0).path("skuId").asString())
                    .isEqualTo("INV-SKU-B");
            assertError(operator.send("GET", route + "?lowStockOnly=yes", null, null), 400, "VALIDATION_FAILED");
            assertError(operator.send("GET", route + "/INV-LOC-A/NO-STOCK", null, null), 404, "NOT_FOUND");
            assertError(operator.send("GET", route + "?locationId=INV-LOC-B", null, null), 403, "FORBIDDEN");

            // 이력은 담당 장소·SKU·참조와 양끝 시각으로 좁히고 저장한 변경 전후 수량을 반환한다.
            jdbc.sql("""
                    INSERT INTO inventory_history (inventory_id,event_type,reference_id,occurred_at,
                        on_hand_before,on_hand_after,reserved_before,reserved_after,defective_before,defective_after)
                    SELECT i.id,'RESERVATION_CREATE',events.reference,events.occurred_at,
                        12,12,2,4,3,3 FROM inventory i JOIN location l ON l.id=i.location_id
                    JOIN product_variant v ON v.id=i.product_variant_id JOIN (
                        SELECT 'INV-EVENT-OLD' AS reference, CAST('2026-05-01 00:00:00.000000' AS DATETIME(6)) AS occurred_at
                        UNION ALL SELECT 'INV-EVENT-NOW',CAST('2026-05-01 00:00:00.000001' AS DATETIME(6))
                    ) events
                    WHERE v.sku_code IN ('INV-SKU-A','INV-SKU-B') AND l.code IN ('INV-LOC-A','INV-LOC-B')
                    """).update();
            var history = "/api/v1/admin/inventory-history";
            assertError(anonymous.send("GET", history, null, null), 401, "UNAUTHENTICATED");
            assertError(staff.send("GET", history, null, null), 403, "FORBIDDEN");
            assertError(operator.send("GET", history + "?locationId=INV-LOC-B", null, null), 403, "FORBIDDEN");
            assertError(operator.send("GET", history + "?from=2026-05-01T00:00:00", null, null), 400, "VALIDATION_FAILED");
            assertError(operator.send("GET", history + "?from=2026-05-02T00:00:00Z&to=2026-05-01T00:00:00Z", null, null),
                    400, "VALIDATION_FAILED");
            var events = readCatalog(operator, history + "?skuId=INV-SKU-A&size=1");
            assertThat(events.path("hasNext").asBoolean()).isTrue();
            var latestEvent = events.path("items").get(0);
            assertThat(latestEvent.path("eventId").asString()).matches("[0-9]+");
            assertThat(latestEvent.path("referenceId").asString()).isEqualTo("INV-EVENT-NOW");
            assertThat(latestEvent.path("locationId").asString()).isEqualTo("INV-LOC-A");
            assertThat(latestEvent.path("before").path("reserved").asInt()).isEqualTo(2);
            assertThat(latestEvent.path("after").path("reserved").asInt()).isEqualTo(4);
            assertThat(latestEvent.path("after").path("onHand").asInt()).isEqualTo(12);
            assertThat(latestEvent.path("after").path("defective").asInt()).isEqualTo(3);
            var filtered = readCatalog(operator, history + "?skuId=INV-SKU-A&referenceId=INV-EVENT-NOW"
                    + "&from=2026-05-01T09:00:00.0000005%2B09:00&to=2026-05-01T00:00:00.000001Z").path("items");
            assertThat(filtered.size()).isEqualTo(1);
            assertThat(filtered.get(0).path("occurredAt").asString()).isEqualTo("2026-05-01T00:00:00.000001Z");
            assertThat(readCatalog(operator, history + "?referenceId=INV-EVENT-OLD&from=2026-05-01T00:00:00.000001Z")
                    .path("items").size()).isZero();

            // 기준 변경은 가용수량을 바꾸지 않는다. 같은 값 반복과 거절 요청은 추가 감사를 남기지 않는다.
            var updatePath = route + "/INV-LOC-A/INV-SKU-A/safety-stock";
            var operatorToken = csrf(operator);
            var newLimit = Map.of("safetyStockQuantity", 8);
            assertError(write(operator, "PUT", updatePath, null, newLimit), 403, "CSRF_INVALID");
            assertError(write(staff, "PUT", updatePath, csrf(staff), newLimit), 403, "FORBIDDEN");
            assertError(write(operator, "PUT", route + "/INV-LOC-B/INV-SKU-A/safety-stock", operatorToken, newLimit),
                    403, "FORBIDDEN");
            assertError(write(operator, "PUT", route + "/INV-LOC-A/MISSING/safety-stock", operatorToken, newLimit),
                    404, "NOT_FOUND");
            for (var invalid : List.of(-1, 2147483648L, "8")) {
                assertError(write(operator, "PUT", updatePath, operatorToken, Map.of("safetyStockQuantity", invalid)),
                        400, "VALIDATION_FAILED");
            }
            var updated = write(operator, "PUT", updatePath, operatorToken, newLimit);
            assertThat(updated.statusCode()).isEqualTo(200);
            assertThat(body(updated).path("availableQuantity").asInt()).isEqualTo(8);
            assertThat(body(updated).path("safetyStockQuantity").asInt()).isEqualTo(8);
            assertThat(readCatalog(operator, route + "?lowStockOnly=true").path("items").size()).isZero();
            assertThat(write(operator, "PUT", updatePath, operatorToken, newLimit).statusCode()).isEqualTo(200);
            assertThat(write(operator, "PUT", updatePath, operatorToken, Map.of("safetyStockQuantity", 0)).statusCode())
                    .isEqualTo(200);
            assertThat(write(operator, "PUT", updatePath, operatorToken, Map.of("safetyStockQuantity", Integer.MAX_VALUE))
                    .statusCode()).isEqualTo(200);
            var latest = readCatalog(operator, route + "/INV-LOC-A/INV-SKU-A");
            assertThat(latest.path("safetyStockQuantity").asInt()).isEqualTo(Integer.MAX_VALUE);
            assertThat(latest.path("onHandQuantity").asInt()).isEqualTo(12);
            assertThat(latest.path("reservedQuantity").asInt()).isEqualTo(4);
            assertThat(latest.path("defectiveQuantity").asInt()).isEqualTo(3);
            assertThat(latest.path("reservationOnHold").asBoolean()).isTrue();
            assertThat(jdbc.sql("""
                    SELECT reason FROM audit_log WHERE operation='SAFETY_STOCK_UPDATE' AND actor_identifier=:employeeId
                    ORDER BY id
                    """).param("employeeId", employeeId).query(String.class).list())
                    .containsExactly("안전재고 기준 변경 9 → 8", "안전재고 기준 변경 8 → 0", "안전재고 기준 변경 0 → 2147483647");

            jdbc.sql("""
                    UPDATE employee SET location_id=(SELECT id FROM location WHERE code='INV-LOC-B') WHERE id=:id
                    """).param("id", Long.parseLong(employeeId)).update();
            assertError(operator.send("GET", route + "/INV-LOC-A/INV-SKU-A", null, null), 403, "FORBIDDEN");
            assertThat(readCatalog(operator, route + "/INV-LOC-B/INV-SKU-A").path("locationId").asString())
                    .isEqualTo("INV-LOC-B");
        }
    }

    // 장소 공개 코드, 기존 본사 데이터, 조회·부분 수정과 본사 관리자 권한을 검증한다.
    @Test
    void managesLocationsByPublicCode() throws Exception {
        try (var admin = new Browser(); var staff = new Browser()) {
            var token = loginAdmin(admin);
            var path = "/api/v1/admin/locations";
            assertThat(readCatalog(admin, path + "/HQ").path("type").asString()).isEqualTo("HEAD_OFFICE");
            var warehouse = created(admin, path, token, Map.of("code", "LOC-WH", "name", "A 물류센터", "type", "WAREHOUSE"));
            var shop = created(admin, path, token, Map.of("code", "LOC-SHOP", "name", "B 매장", "type", "STORE"));
            assertThat(warehouse.path("id").asString()).isEqualTo("LOC-WH");
            assertThat(shop.path("type").asString()).isEqualTo("STORE");
            var page = readCatalog(admin, path + "?q=LOC-&size=1");
            assertThat(page.path("items").get(0).path("code").asString()).isEqualTo("LOC-WH");
            assertThat(page.path("hasNext").asBoolean()).isTrue();
            assertThat(readCatalog(admin, path + "?q=LOC-&size=1&page=1").path("items").get(0).path("code").asString())
                    .isEqualTo("LOC-SHOP");

            var detail = path + "/LOC-WH";
            assertError(write(admin, "POST", path, token, Map.of("code", "LOC-WH", "name", "중복", "type", "WAREHOUSE")),
                    409, "DUPLICATE_RESOURCE");
            assertError(write(admin, "POST", path, token, Map.of("code", "LOC-BAD", "name", "오류", "type", "OFFICE")),
                    400, "VALIDATION_FAILED");
            assertError(write(admin, "PATCH", detail, token, Map.of("type", "STORE")), 400, "VALIDATION_FAILED");
            assertError(write(admin, "PATCH", detail, null, Map.of("active", false)), 403, "CSRF_INVALID");
            assertError(admin.send("GET", path + "/MISSING", null, null), 404, "NOT_FOUND");
            assertThat(login(staff, csrf(staff), "staff", PASSWORD).statusCode()).isEqualTo(200);
            assertError(staff.send("GET", detail, null, null), 403, "FORBIDDEN");

            assertThat(write(admin, "PATCH", detail, token, Map.of("name", "수정 창고", "active", false)).statusCode())
                    .isEqualTo(200);
            var stored = readCatalog(admin, detail);
            assertThat(stored.path("name").asString()).isEqualTo("수정 창고");
            assertThat(stored.path("active").asBoolean()).isFalse();
            assertThat(stored.path("code").asString()).isEqualTo("LOC-WH");
            assertThat(stored.path("type").asString()).isEqualTo("WAREHOUSE");
            assertThat(jdbc.sql("""
                    SELECT operation FROM audit_log WHERE target_type = 'LOCATION' AND target_identifier = 'LOC-WH' ORDER BY id
                    """).query(String.class).list()).containsExactly("LOCATION_CREATE", "LOCATION_UPDATE");
        }
    }

    // 거래처의 검색·페이지·저장·감사를 확인하고 규칙에 어긋나는 변경을 거절한다.
    @Test
    void managesSuppliersThroughTheCatalogContract() throws Exception {
        try (var manager = new Browser(); var staff = new Browser()) {
            var access = catalogManager(manager, "CAT-SUPPLIER");
            var route = "/api/v1/admin/suppliers";
            assertError(manager.send("GET", route + "?size=0", null, null), 400, "VALIDATION_FAILED");
            var first = created(manager, route, access.token(), Map.of("code", "SUP-FABRIC", "name", "A 원단"));
            var second = created(manager, route, access.token(), Map.of("code", "SUP-BUTTON", "name", "B 부자재"));
            var firstId = first.path("id").asString();
            var detail = route + "/" + firstId;
            assertThat(readCatalog(manager, detail).path("active").asBoolean()).isTrue();
            assertThat(readCatalog(manager, route + "?q=SUP-FABRIC").path("items").size()).isEqualTo(1);
            var page = readCatalog(manager, route + "?q=SUP-&size=1");
            assertThat(page.path("items").get(0).path("id").asString()).isEqualTo(firstId);
            assertThat(page.path("hasNext").asBoolean()).isTrue();
            assertThat(readCatalog(manager, route + "?q=SUP-&size=1&page=1").path("items").get(0).path("id").asString())
                    .isEqualTo(second.path("id").asString());

            assertError(write(manager, "POST", route, access.token(), Map.of("code", "SUP-FABRIC", "name", "중복")),
                    409, "DUPLICATE_RESOURCE");
            assertError(write(manager, "POST", route, access.token(), Map.of("code", "잘못된 코드", "name", "거래처")),
                    400, "VALIDATION_FAILED");
            assertError(write(manager, "PATCH", detail, access.token(), Map.of("code", "SUP-NEW")),
                    400, "VALIDATION_FAILED");
            assertError(write(manager, "PATCH", detail, null, Map.of("active", false)), 403, "CSRF_INVALID");
            assertThat(login(staff, csrf(staff), "staff", PASSWORD).statusCode()).isEqualTo(200);
            assertError(write(staff, "PATCH", detail, csrf(staff), Map.of("active", false)), 403, "FORBIDDEN");

            var modified = write(manager, "PATCH", detail, access.token(), Map.of("name", "A 새 원단", "active", false));
            assertThat(modified.statusCode()).isEqualTo(200);
            var stored = readCatalog(manager, detail);
            assertThat(stored.path("name").asString()).isEqualTo("A 새 원단");
            assertThat(stored.path("code").asString()).isEqualTo("SUP-FABRIC");
            assertThat(stored.path("active").asBoolean()).isFalse();
            assertThat(jdbc.sql("""
                    SELECT operation FROM audit_log WHERE target_type='SUPPLIER' AND target_identifier=:id ORDER BY id
                    """).param("id", firstId).query(String.class).list()).containsExactly("SUPPLIER_CREATE", "SUPPLIER_UPDATE");
        }
    }

    // 상품과 SKU 변경을 다시 조회하고, 중복 바코드 실패 시 가격과 감사 기록도 롤백되는지 확인한다.
    @Test
    void managesProductsAndSkusWithoutRewritingIssuedCodes() throws Exception {
        try (var manager = new Browser()) {
            var access = catalogManager(manager, "CAT-PRODUCTS");
            var productRoute = "/api/v1/admin/products";
            var categoryId = created(manager, "/api/v1/admin/categories", access.token(),
                    Map.of("code", "CAT-PRODUCT-C", "name", "의류")).path("id").asText();
            var seasonId = created(manager, "/api/v1/admin/seasons", access.token(),
                    Map.of("code", "CAT-PRODUCT-S", "name", "봄")).path("id").asText();
            var product = created(manager, productRoute, access.token(),
                    Map.of("name", "테스트 상품", "categoryId", categoryId, "seasonId", seasonId));
            var productPath = productRoute + "/" + product.path("productId").asText();
            var otherProduct = created(manager, productRoute, access.token(),
                    Map.of("name", "별도 상품", "categoryId", categoryId));
            var otherSkuPath = productRoute + "/" + otherProduct.path("productId").asText() + "/skus";
            var skuInput = Map.of("color", "검은색".repeat(24), "size", "M", "barcode", "CAT_BARCODE_A",
                    "purchaseCost", "14000", "basePrice", "999999999999999");
            var sku = created(manager, productPath + "/skus", access.token(), skuInput);
            var skuId = sku.path("skuId").asText();
            assertThat(skuId).matches("P[0-9]{6,19}-C[0-9A-F]{8}-M");
            assertThat(sku.path("basePrice").asText()).isEqualTo("999999999999999");
            assertThat(sku.path("basePrice").isTextual()).isTrue();
            assertError(write(manager, "POST", otherSkuPath, access.token(), skuInput), 409, "DUPLICATE_RESOURCE");
            assertError(write(manager, "POST", productPath + "/skus", access.token(),
                    Map.of("color", "검정", "size", "S", "basePrice", 1000, "purchaseCost", "400")), 400, "VALIDATION_FAILED");
            var secondSku = created(manager, otherSkuPath, access.token(),
                    Map.of("color", "흰색", "size", "S", "barcode", "CATXBARCODE_B", "purchaseCost", "500", "basePrice", "1000"));
            var otherSkuId = secondSku.path("skuId").asText();
            assertThat(otherSkuId).isNotEqualTo(skuId);
            var otherSkuAdminPath = "/api/v1/admin/skus/" + otherSkuId;
            assertError(write(manager, "PATCH", otherSkuAdminPath, access.token(),
                    Map.of("barcode", "CAT_BARCODE_A", "basePrice", "1200")), 409, "DUPLICATE_RESOURCE");
            assertThat(jdbc.sql("SELECT base_price FROM product_variant WHERE sku_code = :code").param("code", otherSkuId)
                    .query(Long.class).single()).isEqualTo(1000L);
            assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE operation = 'SKU_UPDATE' AND target_identifier = :code")
                    .param("code", otherSkuId).query(Long.class).single()).isZero();

            var skuPath = "/api/v1/admin/skus/" + skuId;
            assertError(write(manager, "PATCH", skuPath, access.token(), Map.of("skuId", otherSkuId)),
                    400, "VALIDATION_FAILED");
            var hits = readCatalog(manager, productRoute + "?q=CAT_BARCODE&categoryId=" + categoryId
                    + "&seasonId=" + seasonId + "&active=true&size=1");
            assertThat(hits.path("items").size()).isEqualTo(1);
            assertThat(hits.path("items").get(0).path("skus").get(0).path("skuId").asText()).isEqualTo(skuId);
            assertThat(hits.path("hasNext").asBoolean()).isFalse();
            assertThat(readCatalog(manager, productRoute + "?q=CAT_BARCODE").path("items").size()).isEqualTo(1);
            assertThat(readCatalog(manager, productRoute + "?q=" + skuId).path("items").size()).isEqualTo(1);

            var changed = manager.send("PATCH", skuPath, access.token(), """
                    {"barcode":null,"basePrice":"23000","active":false}
                    """);
            assertThat(changed.statusCode()).isEqualTo(200);
            assertThat(body(changed).path("skuId").asText()).isEqualTo(skuId);
            assertThat(body(changed).path("barcode").isNull()).isTrue();
            var traceId = changed.headers().firstValue("X-Trace-Id").orElseThrow();
            assertThat(jdbc.sql("""
                    SELECT target_identifier FROM audit_log WHERE operation = 'SKU_UPDATE' AND trace_id = :traceId
                    """).param("traceId", traceId).query(String.class).single()).isEqualTo(skuId);
            assertThat(manager.send("PATCH", productPath, access.token(), """
                    {"name":"수정 상품","seasonId":null,"active":false}
                    """).statusCode()).isEqualTo(200);
            var detail = readCatalog(manager, productPath);
            assertThat(detail.path("seasonId").isNull()).isTrue();
            assertThat(detail.path("name").asText()).isEqualTo("수정 상품");
            assertThat(detail.path("active").asBoolean()).isFalse();
            assertThat(detail.path("skus").get(0).path("purchaseCost").asText()).isEqualTo("14000");
            assertThat(detail.path("skus").get(0).path("basePrice").asText()).isEqualTo("23000");
            assertThat(detail.path("skus").get(0).path("active").asBoolean()).isFalse();

            assertError(write(manager, "POST", productRoute, access.token(), Map.of("name", "미등록 분류", "categoryId", "99999999")),
                    400, "VALIDATION_FAILED");
            assertError(write(manager, "PATCH", "/api/v1/admin/skus/SKU-missing", access.token(), Map.of("active", false)),
                    404, "NOT_FOUND");
        }
    }

    // 같은 상품·옵션의 동시 요청에도 충돌 없는 코드를 발급하고 기존 코드의 수정 경로를 보존한다.
    @Test
    void issuesReadableSkuCodesForConcurrentRequestsAndKeepsLegacyCodes() throws Exception {
        try (var manager = new Browser(); var requests = Executors.newVirtualThreadPerTaskExecutor()) {
            var access = catalogManager(manager, "CAT-SKU-CODES");
            var categoryId = created(manager, "/api/v1/admin/categories", access.token(),
                    Map.of("code", "CAT-SKU-C", "name", "셔츠")).path("id").asString();
            var product = created(manager, "/api/v1/admin/products", access.token(),
                    Map.of("name", "SKU 코드 발급 테스트", "categoryId", categoryId));
            var productId = product.path("productId").asString();
            var path = "/api/v1/admin/products/" + productId + "/skus";
            var prefix = String.format(Locale.ROOT, "P%06d-NV-M", Long.parseLong(productId));
            jdbc.sql("""
                    INSERT INTO product_variant (product_id, sku_code, color, size, purchase_cost, base_price)
                    VALUES (:productId, 'SKU-LEGACY-TEST', '블랙', 'S', 1000, 2000)
                    """).param("productId", Long.parseLong(productId)).update();

            var first = requests.submit(() -> created(manager, path, access.token(),
                    Map.of("color", "네이비", "size", "M", "barcode", "SKU-CODE-NV-1", "purchaseCost", "14000", "basePrice", "28000")));
            var second = requests.submit(() -> created(manager, path, access.token(),
                    Map.of("color", "Navy", "size", "Ｍ", "barcode", "SKU-CODE-NV-2", "purchaseCost", "14000", "basePrice", "28000")));
            assertThat(List.of(first.get().path("skuId").asString(), second.get().path("skuId").asString()))
                    .containsExactlyInAnyOrder(prefix, prefix + "-02");

            var free = created(manager, path, access.token(),
                    Map.of("color", "검정", "size", "프리사이즈", "purchaseCost", "1000", "basePrice", "2000"));
            assertThat(free.path("skuId").asString()).isEqualTo(prefix.replace("-NV-M", "-BK-FREE"));

            var legacy = write(manager, "PATCH", "/api/v1/admin/skus/SKU-LEGACY-TEST",
                    access.token(), Map.of("active", false));
            assertThat(legacy.statusCode()).isEqualTo(200);
            assertThat(body(legacy).path("skuId").asString()).isEqualTo("SKU-LEGACY-TEST");
            assertThat(readCatalog(manager, "/api/v1/admin/products?q=" + prefix).path("items").size()).isEqualTo(1);
        }
    }

    // 미인증, 일반 직원, CSRF 누락과 권한이 회수된 기존 세션의 요청을 각각 거절한다.
    @Test
    void protectsCatalogReadsAndWritesWithCurrentPermissionAndCsrf() throws Exception {
        try (var anonymous = new Browser(); var manager = new Browser(); var staff = new Browser(); var admin = new Browser()) {
            var route = "/api/v1/admin/categories";
            var request = Map.of("code", "CAT-DENIED", "name", "등록 차단 확인");
            assertError(anonymous.send("GET", route, null, null), 401, "UNAUTHENTICATED");
            assertThat(login(staff, csrf(staff), "staff", PASSWORD).statusCode()).isEqualTo(200);
            assertError(staff.send("GET", route, null, null), 403, "FORBIDDEN");
            assertError(write(staff, "POST", route, csrf(staff), request), 403, "FORBIDDEN");

            var access = catalogManager(manager, "CAT-REVOKED");
            assertError(write(manager, "POST", route, null, request), 403, "CSRF_INVALID");
            assertThat(write(admin, "PUT", ADMIN_PATH + "/" + access.employeeId() + "/roles", loginAdmin(admin),
                    Map.of("roleIds", List.of())).statusCode()).isEqualTo(200);
            assertError(manager.send("GET", route, null, null), 403, "FORBIDDEN");
            assertError(write(manager, "POST", route, access.token(), request), 403, "FORBIDDEN");
            assertThat(jdbc.sql("SELECT COUNT(*) FROM category WHERE code = 'CAT-DENIED'").query(Long.class).single())
                    .isZero();
        }
    }

    // 마이그레이션에 등록된 역할을 실제 관리자 API로 부여하고 직원 세션을 만든다.
    private CatalogAccess catalogManager(Browser manager, String employeeCode) throws Exception {
        try (var admin = new Browser()) {
            var token = loginAdmin(admin);
            var employeeId = register(admin, token, employeeCode).path("id").asText();
            var path = ADMIN_PATH + "/" + employeeId;
            assertThat(write(admin, "POST", path + "/account", token,
                    Map.of("loginId", employeeCode, "password", PASSWORD)).statusCode()).isEqualTo(201);
            var roleId = jdbc.sql("SELECT id FROM `role` WHERE code = 'CATALOG_MANAGER'").query(Long.class).single();
            assertThat(write(admin, "PUT", path + "/roles", token, Map.of("roleIds", List.of(roleId.toString())))
                    .statusCode()).isEqualTo(200);
            assertThat(login(manager, csrf(manager), employeeCode, PASSWORD).statusCode()).isEqualTo(200);
            return new CatalogAccess(employeeId, csrf(manager));
        }
    }

    private JsonNode created(Browser browser, String path, String token, Map<String, ?> data) throws Exception {
        var response = write(browser, "POST", path, token, data);
        assertThat(response.statusCode()).as("%s: %s", path, response.body()).isEqualTo(201);
        return body(response);
    }

    private JsonNode readCatalog(Browser browser, String path) throws Exception {
        var response = browser.send("GET", path, null, null);
        assertThat(response.statusCode()).as("%s: %s", path, response.body()).isEqualTo(200);
        return body(response);
    }

    private record CatalogAccess(String employeeId, String token) {
    }

    // 원자적 다품목 예약, 중복 요청, 채널 범위, 해제, 만료와 재고 이력을 실제 MySQL에서 확인한다.
    @Test
    void reservesAndReleasesChannelInventoryAtomically() throws Exception {
        jdbc.sql("INSERT INTO location (code,name,type) VALUES ('RSV-WH','예약 물류센터','WAREHOUSE')").update();
        jdbc.sql("INSERT INTO category (code,name) VALUES ('RSV-CAT','예약 검증 분류')").update();
        jdbc.sql("""
                INSERT INTO product (name,category_id) SELECT '예약 검증 상품',id FROM category WHERE code='RSV-CAT'
                """).update();
        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price)
                SELECT id,'RSV-SKU-A','블랙','M',1000,2000 FROM product WHERE name='예약 검증 상품'
                """).update();
        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price)
                SELECT id,'RSV-SKU-B','화이트','M',1000,2000 FROM product WHERE name='예약 검증 상품'
                """).update();
        jdbc.sql("""
                INSERT INTO inventory (product_variant_id,location_id,on_hand_quantity)
                SELECT v.id,l.id,CASE WHEN v.sku_code='RSV-SKU-A' THEN 5 ELSE 1 END
                FROM product_variant v CROSS JOIN location l
                WHERE v.sku_code IN ('RSV-SKU-A','RSV-SKU-B') AND l.code='RSV-WH'
                """).update();
        var scopes = List.of("reservations:read", "reservations:write");
        var token = serviceJwtTokens.issue("shop-rsv", scopes, List.of("RSV-WH"), "SHOP");
        var otherChannel = serviceJwtTokens.issue("pos-rsv", scopes, List.of("RSV-WH"), "POS");
        var otherPlace = serviceJwtTokens.issue("shop-other", scopes, List.of("HQ"), "SHOP");
        var readOnly = serviceJwtTokens.issue("shop-read", List.of("reservations:read"), List.of("RSV-WH"), "SHOP");
        String route = "/api/v1/inventory-reservations";

        try (var client = HttpClient.newHttpClient(); var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            var twoItems = Map.of("reservationRequestId", "REQ-FAIL", "externalTransactionId", "ORDER-FAIL",
                    "locationId", "RSV-WH", "items", List.of(Map.of("skuId", "RSV-SKU-A", "quantity", 2),
                            Map.of("skuId", "RSV-SKU-B", "quantity", 2)));
            assertError(reservationRequest(client, "POST", route, token, "rollback", twoItems), 409, "INSUFFICIENT_STOCK");
            assertThat(reserved("RSV-SKU-A")).isZero();
            assertThat(reserved("RSV-SKU-B")).isZero();
            assertError(reservationRequest(client, "POST", route, readOnly, "scope-test", twoItems), 403, "FORBIDDEN");
            assertError(reservationRequest(client, "POST", route, otherPlace, "place-test", twoItems), 403, "FORBIDDEN");
            assertError(reservationRequest(client, "POST", route, otherChannel, "type-test", twoItems), 403, "FORBIDDEN");
            assertError(reservationRequest(client, "POST", route, token, null, twoItems), 400, "VALIDATION_FAILED");

            var normal = reserve("REQ-1", "ORDER-1", "RSV-SKU-A", 2);
            var create = reservationRequest(client, "POST", route, token, "first", normal);
            assertThat(create.statusCode()).isEqualTo(201);
            var body = body(create);
            var code = body.path("reservationId").asString();
            assertThat(body.path("reservationRequestId").asString()).isEqualTo("REQ-1");
            assertThat(Duration.between(Instant.parse(body.path("createdAt").asString()), Instant.parse(body.path("expiresAt").asString())))
                    .isEqualTo(Duration.ofMinutes(10));
            assertThat(body(reservationRequest(client, "POST", route, token, "first", normal))
                    .path("reservationId").asString()).isEqualTo(code);
            assertThat(body(reservationRequest(client, "POST", route, token, "another-key", normal))
                    .path("reservationId").asString()).isEqualTo(code);
            assertThat(reserved("RSV-SKU-A")).isEqualTo(2);
            assertError(reservationRequest(client, "POST", route, token, "first", reserve("REQ-1", "ORDER-1", "RSV-SKU-A", 3)),
                    409, "IDEMPOTENCY_CONFLICT");
            assertError(reservationRequest(client, "POST", route, token, "live-order", reserve("REQ-OTHER", "ORDER-1", "RSV-SKU-A", 1)),
                    409, "STATE_CONFLICT");
            assertThat(body(channelGet(client, route + "?externalTransactionId=ORDER-1", token)).path("items").size())
                    .isEqualTo(1);
            assertError(channelGet(client, route + "/" + code, otherChannel), 404, "NOT_FOUND");
            assertError(channelGet(client, route + "/" + code, otherPlace), 403, "FORBIDDEN");
            assertThat(reservationRequest(client, "DELETE", route + "/" + code, token, "release", null).statusCode()).isEqualTo(204);
            assertThat(reservationRequest(client, "DELETE", route + "/" + code, token, "release", null).statusCode()).isEqualTo(204);
            assertThat(reserved("RSV-SKU-A")).isZero();
            assertThat(body(channelGet(client, route + "/" + code, token)).path("status").asString()).isEqualTo("RELEASED");

            var first = calls.submit(() -> reservationRequest(client, "POST", route, token, "parallel-1",
                    reserve("REQ-P1", "ORDER-P1", "RSV-SKU-A", 4)).statusCode());
            var second = calls.submit(() -> reservationRequest(client, "POST", route, token, "parallel-2",
                    reserve("REQ-P2", "ORDER-P2", "RSV-SKU-A", 4)).statusCode());
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(201, 409);
            assertThat(reserved("RSV-SKU-A")).isEqualTo(4);

            var expiring = reservationRequest(client, "POST", route, token, "expired", reserve("REQ-EXP", "ORDER-EXP", "RSV-SKU-B", 1));
            assertThat(expiring.statusCode()).isEqualTo(201);
            String expiredCode = body(expiring).path("reservationId").asString();
            jdbc.sql("UPDATE inventory_reservation SET expires_at=UTC_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE reservation_code=:code")
                    .param("code", expiredCode).update();
            reservations.expireShop(expiredCode);
            reservations.expireShop(expiredCode);
            assertThat(body(channelGet(client, route + "/" + expiredCode, token)).path("status").asString()).isEqualTo("EXPIRED");
            assertThat(reserved("RSV-SKU-B")).isZero();
            assertThat(jdbc.sql("SELECT COUNT(*) FROM inventory_history WHERE reference_id=:code")
                    .param("code", expiredCode).query(Long.class).single()).isEqualTo(2L);
        }
    }

    // 직원 세션의 권한과 최신 장소 배정이 목록·상세 양쪽에 적용되는지 확인한다.
    @Test
    void readsOnlyAssignedStaffReservations() throws Exception {
        jdbc.sql("""
                INSERT INTO location (code,name,type) VALUES
                    ('STAFF-RSV-A','예약 조회 창고','WAREHOUSE'),('STAFF-RSV-B','다른 예약 창고','WAREHOUSE')
                """).update();
        jdbc.sql("""
                INSERT INTO inventory_reservation
                    (reservation_code,source_system,reservation_request_id,external_transaction_id,request_hash,location_id,status,created_at)
                SELECT CONCAT('STAFF-RSV-',r.code),'SHOP',CONCAT('STAFF-RSV-REQ-',r.code),'STAFF-RSV-ORDER',
                    SHA2(r.code,256),l.id,r.status,UTC_TIMESTAMP(6) + INTERVAL r.sequence SECOND
                FROM location l JOIN (
                    SELECT 'ACTIVE' AS code, 'ACTIVE' AS status, 'STAFF-RSV-A' AS location_code, 1 AS sequence
                    UNION ALL SELECT 'RELEASED','RELEASED','STAFF-RSV-A',2
                    UNION ALL SELECT 'OTHER','RELEASED','STAFF-RSV-B',3
                ) r ON r.location_code=l.code
                """).update();

        try (var admin = new Browser(); var operator = new Browser(); var member = new Browser();
             var anonymous = new Browser(); var channel = HttpClient.newHttpClient()) {
            var adminToken = loginAdmin(admin);
            var employee = created(admin, ADMIN_PATH, adminToken,
                    Map.of("employeeCode", "STAFF-RSV-OP", "name", "예약 조회 담당", "locationId", "STAFF-RSV-A"));
            var employeePath = ADMIN_PATH + "/" + employee.path("id").asString();
            assertThat(write(admin, "POST", employeePath + "/account", adminToken,
                    Map.of("loginId", "staff-rsv-op", "password", PASSWORD)).statusCode()).isEqualTo(201);
            var role = jdbc.sql("SELECT id FROM `role` WHERE code='INVENTORY_OPERATOR'").query(Long.class).single();
            assertThat(write(admin, "PUT", employeePath + "/roles", adminToken,
                    Map.of("roleIds", List.of(role.toString()))).statusCode()).isEqualTo(200);
            assertThat(login(operator, csrf(operator), "staff-rsv-op", PASSWORD).statusCode()).isEqualTo(200);
            assertThat(login(member, csrf(member), "staff", PASSWORD).statusCode()).isEqualTo(200);

            var route = "/api/v1/admin/inventory-reservations";
            var token = serviceJwtTokens.issue("staff-rsv-channel", List.of("inventory:read", "reservations:read"),
                    List.of("STAFF-RSV-A"), "SHOP");
            assertError(channelGet(channel, route, token), 401, "UNAUTHENTICATED");
            assertError(anonymous.send("GET", route, null, null), 401, "UNAUTHENTICATED");
            assertError(member.send("GET", route, null, null), 403, "FORBIDDEN");
            assertError(operator.send("GET", route + "?locationId=STAFF-RSV-B", null, null), 403, "FORBIDDEN");
            assertError(operator.send("GET", route + "?status=MISSING", null, null), 400, "VALIDATION_FAILED");
            assertError(operator.send("GET", route + "?size=101", null, null), 400, "VALIDATION_FAILED");
            var list = readCatalog(operator, route + "?locationId=STAFF-RSV-A&size=1");
            assertThat(list.path("items").get(0).path("reservationId").asString()).isEqualTo("STAFF-RSV-RELEASED");
            assertThat(list.path("hasNext").asBoolean()).isTrue();
            var matching = readCatalog(operator, route + "?status=ACTIVE&externalTransactionId=STAFF-RSV-ORDER");
            assertThat(matching.path("items").size()).isEqualTo(1);
            assertThat(matching.path("items").get(0).path("reservationId").asString()).isEqualTo("STAFF-RSV-ACTIVE");
            assertThat(readCatalog(operator, route + "?externalTransactionId=MISSING").path("items").size()).isZero();
            assertThat(readCatalog(operator, route + "/STAFF-RSV-ACTIVE").path("status").asString()).isEqualTo("ACTIVE");
            assertError(operator.send("GET", route + "/STAFF-RSV-OTHER", null, null), 404, "NOT_FOUND");
        }
    }

    // Shop은 결제 후 예약을 유지하고 POS는 같은 커밋에서 보유·예약 수량을 함께 차감한다.
    @Test
    void confirmsChannelSalesAndRecoversTheSameTransaction() throws Exception {
        jdbc.sql("""
                INSERT INTO location (code,name,type) VALUES
                    ('SALE-WH','판매 물류센터','WAREHOUSE'),('SALE-STORE','판매 매장','STORE')
                """).update();
        jdbc.sql("INSERT INTO category (code,name) VALUES ('SALE-CAT','판매 검증 분류')").update();
        jdbc.sql("""
                INSERT INTO product (name,category_id) SELECT '판매 검증 상품',id FROM category WHERE code='SALE-CAT'
                """).update();
        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price)
                SELECT p.id,sku.code,'네이비','M',1000,2000 FROM product p
                CROSS JOIN (SELECT 'SALE-SKU-A' AS code UNION ALL SELECT 'SALE-SKU-B') sku
                WHERE p.name='판매 검증 상품'
                """).update();
        jdbc.sql("""
                INSERT INTO inventory (product_variant_id,location_id,on_hand_quantity)
                SELECT v.id, l.id, 20 FROM product_variant v CROSS JOIN location l
                WHERE v.sku_code IN ('SALE-SKU-A','SALE-SKU-B') AND l.code IN ('SALE-WH','SALE-STORE')
                """).update();

        var scopes = List.of("sales:read", "sales:write", "reservations:read", "reservations:write");
        var shop = serviceJwtTokens.issue("shop-sales", scopes, List.of("SALE-WH"), "SHOP");
        var pos = serviceJwtTokens.issue("pos-sales", scopes, List.of("SALE-STORE"), "POS");
        var wrongPlace = serviceJwtTokens.issue("shop-sales-other", scopes, List.of("HQ"), "SHOP");
        var readOnly = serviceJwtTokens.issue("shop-sales-read", List.of("sales:read"), List.of("SALE-WH"), "SHOP");
        String saleRoute = "/api/v1/sales";
        String reservationsRoute = "/api/v1/inventory-reservations";

        try (var client = HttpClient.newHttpClient(); var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            String online = saleReservation(client, shop, "ONLINE-ORDER", "SALE-WH");
            var items = List.of(saleLine("ITEM-1", "SALE-SKU-A", 1), saleLine("ITEM-2", "SALE-SKU-A", 1),
                    saleLine("ITEM-3", "SALE-SKU-B", 3));
            var onlineInput = saleRequest("ONLINE-ORDER", online, "SALE-WH", items);
            assertError(reservationRequest(client, "POST", saleRoute, readOnly, "sale-reader", onlineInput),
                    403, "FORBIDDEN");
            assertError(reservationRequest(client, "POST", saleRoute, wrongPlace, "sale-location", onlineInput),
                    403, "FORBIDDEN");
            assertError(reservationRequest(client, "POST", saleRoute, shop, "sale-quantity",
                    saleRequest("ONLINE-ORDER", online, "SALE-WH", items.subList(0, 2))), 409, "STATE_CONFLICT");

            var confirmed = reservationRequest(client, "POST", saleRoute, shop, "online-first", onlineInput);
            assertThat(confirmed.statusCode()).isEqualTo(201);
            var onlineSale = body(confirmed);
            var onlineId = onlineSale.path("saleId").asString();
            assertThat(onlineSale.path("status").asString()).isEqualTo("CONFIRMED");
            assertThat(onlineSale.path("recognizedAt").isNull()).isTrue();
            assertThat(onlineSale.path("shippedAt").isNull()).isTrue();
            var reversed = saleRequest("ONLINE-ORDER", online, "SALE-WH", items.reversed());
            assertThat(body(reservationRequest(client, "POST", saleRoute, shop, "online-first", reversed))
                    .path("saleId").asString()).isEqualTo(onlineId);
            assertThat(body(reservationRequest(client, "POST", saleRoute, shop, "online-recover", onlineInput))
                    .path("saleId").asString()).isEqualTo(onlineId);
            assertError(reservationRequest(client, "POST", saleRoute, shop, "online-first",
                    saleRequest("OTHER", online, "SALE-WH", items)), 409, "IDEMPOTENCY_CONFLICT");
            assertThat(body(channelGet(client, saleRoute + "?externalTransactionId=ONLINE-ORDER", readOnly))
                    .path("items").get(0).path("saleId").asString()).isEqualTo(onlineId);
            assertError(channelGet(client, saleRoute + "/" + onlineId, pos), 404, "NOT_FOUND");
            assertError(channelGet(client, saleRoute + "/" + onlineId, wrongPlace), 404, "NOT_FOUND");
            assertError(channelGet(client, saleRoute + "?externalTransactionId=ONLINE-ORDER&sourceSystem=POS", shop),
                    403, "FORBIDDEN");
            assertThat(saleStock("SALE-WH", "SALE-SKU-A")).containsExactly(20, 2);
            assertChannelAudit("shop-sales", "SALE_CONFIRM", "SALE", onlineId, List.of(confirmed));

            // 결제된 예약은 기한이 지나도 출고 대기 상태를 유지하며 기존 해제 경로로 취소가 가능하다.
            forceSaleExpiry(online);
            reservations.expireShop(online);
            assertThat(body(channelGet(client, reservationsRoute + "/" + online, shop)).path("status").asString())
                    .isEqualTo("CONFIRMED");
            assertThat(reservationRequest(client, "DELETE", reservationsRoute + "/" + online, shop, "online-cancel", null)
                    .statusCode()).isEqualTo(204);
            assertThat(body(channelGet(client, saleRoute + "/" + onlineId, shop)).path("status").asString()).isEqualTo("CANCELLED");
            assertThat(saleStock("SALE-WH", "SALE-SKU-A")).containsExactly(20, 0);

            String expired = saleReservation(client, shop, "EXPIRED-ORDER", "SALE-WH");
            forceSaleExpiry(expired);
            assertError(reservationRequest(client, "POST", saleRoute, shop, "expired-sale",
                    saleRequest("EXPIRED-ORDER", expired, "SALE-WH", items)), 409, "RESERVATION_EXPIRED");
            assertThat(body(channelGet(client, saleRoute + "?externalTransactionId=EXPIRED-ORDER", shop))
                    .path("items").size()).isZero();

            String inStore = saleReservation(client, pos, "STORE-ORDER", "SALE-STORE");
            var storeInput = saleRequest("STORE-ORDER", inStore, "SALE-STORE", items);
            // 두 번째 SKU 차감이 실패해도 앞서 차감한 SKU와 판매 스냅샷을 함께 롤백한다.
            jdbc.sql("""
                    UPDATE inventory i JOIN product_variant v ON v.id=i.product_variant_id
                    JOIN location l ON l.id=i.location_id SET i.reserved_quantity=0
                    WHERE l.code='SALE-STORE' AND v.sku_code='SALE-SKU-B'
                    """).update();
            assertError(reservationRequest(client, "POST", saleRoute, pos, "pos-first", storeInput), 409, "STATE_CONFLICT");
            assertThat(saleStock("SALE-STORE", "SALE-SKU-A")).containsExactly(20, 2);
            assertThat(body(channelGet(client, saleRoute + "?externalTransactionId=STORE-ORDER", pos))
                    .path("items").size()).isZero();
            jdbc.sql("""
                    UPDATE inventory i JOIN product_variant v ON v.id=i.product_variant_id
                    JOIN location l ON l.id=i.location_id SET i.reserved_quantity=3
                    WHERE l.code='SALE-STORE' AND v.sku_code='SALE-SKU-B'
                    """).update();
            var first = calls.submit(() -> reservationRequest(client, "POST", saleRoute, pos, "pos-first", storeInput));
            var second = calls.submit(() -> reservationRequest(client, "POST", saleRoute, pos, "pos-again", storeInput));
            var posResponse = first.get();
            var posRetry = second.get();
            assertThat(List.of(posResponse.statusCode(), posRetry.statusCode())).containsExactly(201, 201);
            var sale = body(posResponse);
            var saleId = sale.path("saleId").asString();
            assertThat(body(posRetry).path("saleId").asString()).isEqualTo(saleId);
            assertThat(sale.path("status").asString()).isEqualTo("COMPLETED");
            assertChannelAudit("pos-sales", "SALE_CONFIRM", "SALE", saleId, List.of(posResponse, posRetry));
            assertThat(sale.path("recognizedAt").asString()).isEqualTo(sale.path("confirmedAt").asString());
            assertThat(sale.path("items").get(0).path("paidAmount").asString()).isEqualTo("1900");
            assertThat(saleStock("SALE-STORE", "SALE-SKU-A")).containsExactly(18, 0);
            assertThat(saleStock("SALE-STORE", "SALE-SKU-B")).containsExactly(17, 0);
            assertThat(body(channelGet(client, reservationsRoute + "/" + inStore, pos)).path("status").asString())
                    .isEqualTo("CONSUMED");
            assertError(reservationRequest(client, "DELETE", reservationsRoute + "/" + inStore, pos, "pos-cancel", null),
                    409, "STATE_CONFLICT");
            assertThat(jdbc.sql("""
                    SELECT COUNT(*) FROM inventory_history
                    WHERE reference_id=:id AND on_hand_before-on_hand_after=reserved_before-reserved_after
                    """).param("id", saleId).query(Long.class).single()).isEqualTo(2L);
        }
    }

    private String saleReservation(HttpClient client, String token, String order, String location) throws Exception {
        var result = reservationRequest(client, "POST", "/api/v1/inventory-reservations", token, order,
                Map.of("reservationRequestId", "REQ-" + order, "externalTransactionId", order, "locationId", location,
                        "items", List.of(Map.of("skuId", "SALE-SKU-A", "quantity", 2),
                                Map.of("skuId", "SALE-SKU-B", "quantity", 3))));
        assertThat(result.statusCode()).isEqualTo(201);
        return body(result).path("reservationId").asString();
    }

    private Map<String, ?> saleRequest(String order, String reservation, String location, List<Map<String, ?>> items) {
        return Map.of("externalTransactionId", order, "reservationId", reservation, "locationId", location,
                "paymentId", "PAY-TEST", "paidAt", "2026-03-01T13:00:00+09:00", "items", items);
    }

    private Map<String, ?> saleLine(String id, String sku, int quantity) {
        return Map.of("externalItemId", id, "skuId", sku, "productName", "판매 검증", "quantity", quantity,
                "unitPrice", "2000", "discountAmount", "100", "paidAmount", Long.toString(2000L * quantity - 100));
    }

    private List<Integer> saleStock(String location, String sku) {
        return jdbc.sql("""
                SELECT i.on_hand_quantity,i.reserved_quantity FROM inventory i
                JOIN location l ON l.id=i.location_id JOIN product_variant v ON v.id=i.product_variant_id
                WHERE l.code=:location AND v.sku_code=:sku
                """).param("location", location).param("sku", sku)
                .query((row, index) -> List.of(row.getInt(1), row.getInt(2))).single();
    }

    private void forceSaleExpiry(String code) {
        jdbc.sql("UPDATE inventory_reservation SET expires_at=UTC_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE reservation_code=:code")
                .param("code", code).update();
    }

    // 출고 재시도와 취소 경합을 실제 원장 수량, 판매 상태, 감사 이력으로 검증한다.
    @Test
    void shipsTheWholeShopOrderOnceAndSerializesCancellation() throws Exception {
        jdbc.sql("""
                INSERT INTO location (code,name,type) VALUES
                    ('SHIP-WH','출고 센터','WAREHOUSE'),('SHIP-OTHER','다른 출고 센터','WAREHOUSE')
                """).update();
        jdbc.sql("INSERT INTO category (code,name) VALUES ('SHIP-CAT','출고 검증 분류')").update();
        jdbc.sql("""
                INSERT INTO product (name,category_id) SELECT '출고 검증 상품',id FROM category WHERE code='SHIP-CAT'
                """).update();
        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price)
                SELECT p.id,sku.code,'네이비','M',1000,2000 FROM product p
                CROSS JOIN (SELECT 'SHIP-SKU-A' AS code UNION ALL SELECT 'SHIP-SKU-B') sku
                WHERE p.name='출고 검증 상품'
                """).update();
        jdbc.sql("""
                INSERT INTO inventory (product_variant_id,location_id,on_hand_quantity)
                SELECT v.id,l.id,20 FROM product_variant v CROSS JOIN location l
                WHERE v.sku_code IN ('SHIP-SKU-A','SHIP-SKU-B') AND l.code='SHIP-WH'
                """).update();
        var channel = serviceJwtTokens.issue("shop-shipment", List.of("sales:read", "sales:write", "reservations:read",
                "reservations:write"), List.of("SHIP-WH"), "SHOP");
        String route = "/api/v1/shipments";
        String reservationRoute = "/api/v1/inventory-reservations";

        try (var admin = new Browser(); var operator = new Browser(); var staff = new Browser();
             var client = HttpClient.newHttpClient(); var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            var adminToken = loginAdmin(admin);
            var employee = created(admin, ADMIN_PATH, adminToken,
                    Map.of("employeeCode", "SHIP-OP", "name", "출고 담당", "locationId", "SHIP-WH"));
            var employeePath = ADMIN_PATH + "/" + employee.path("id").asString();
            assertThat(write(admin, "POST", employeePath + "/account", adminToken,
                    Map.of("loginId", "shipping-operator", "password", PASSWORD)).statusCode()).isEqualTo(201);
            var role = jdbc.sql("SELECT id FROM `role` WHERE code='INVENTORY_OPERATOR'").query(Long.class).single();
            assertThat(write(admin, "PUT", employeePath + "/roles", adminToken,
                    Map.of("roleIds", List.of(role.toString()))).statusCode()).isEqualTo(200);
            assertThat(login(operator, csrf(operator), "shipping-operator", PASSWORD).statusCode()).isEqualTo(200);
            assertThat(login(staff, csrf(staff), "staff", PASSWORD).statusCode()).isEqualTo(200);
            String staffToken = csrf(operator);

            var first = shipmentSale(client, channel, "SHIP-ORDER-1");
            String reservationId = first.path("reservationId").asString();
            String saleId = first.path("saleId").asString();
            assertError(channelGet(client, route, channel), 401, "UNAUTHENTICATED");
            assertError(shipRequest(staff, route, csrf(staff), "ship-key", reservationId), 403, "FORBIDDEN");
            assertError(shipRequest(operator, route, null, "ship-key", reservationId), 403, "CSRF_INVALID");
            assertError(shipRequest(operator, route, staffToken, null, reservationId), 400, "VALIDATION_FAILED");
            assertError(operator.send("GET", route + "?locationId=SHIP-OTHER", null, null), 403, "FORBIDDEN");

            var posted = shipRequest(operator, route, staffToken, "ship-key", reservationId);
            assertThat(posted.statusCode()).isEqualTo(201);
            var shipment = body(posted);
            String code = shipment.path("shipmentId").asString();
            assertThat(shipment.path("items").size()).isEqualTo(2);
            assertThat(body(shipRequest(operator, route, staffToken, "ship-key", reservationId)).path("shipmentId").asString())
                    .isEqualTo(code);
            assertThat(body(shipRequest(operator, route, staffToken, "ship-retry", reservationId)).path("shipmentId").asString())
                    .isEqualTo(code);
            assertThat(readCatalog(operator, route + "?reservationId=" + reservationId).path("items").get(0)
                    .path("shipmentId").asString()).isEqualTo(code);
            assertThat(readCatalog(operator, route + "/" + code).path("externalTransactionId").asString())
                    .isEqualTo("SHIP-ORDER-1");
            var shippedSale = body(channelGet(client, "/api/v1/sales/" + saleId, channel));
            assertThat(shippedSale.path("status").asString()).isEqualTo("SHIPPED");
            assertThat(shippedSale.path("recognizedAt").asString()).isEqualTo(shipment.path("shippedAt").asString());
            assertThat(shippedSale.path("shippedAt").asString()).isEqualTo(shipment.path("shippedAt").asString());
            assertThat(saleStock("SHIP-WH", "SHIP-SKU-A")).containsExactly(18, 0);
            assertThat(saleStock("SHIP-WH", "SHIP-SKU-B")).containsExactly(17, 0);
            assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE operation='SHIPMENT_CONFIRM' AND target_identifier=:code")
                    .param("code", code).query(Long.class).single()).isEqualTo(1L);
            assertThat(jdbc.sql("SELECT COUNT(*) FROM inventory_history WHERE reference_id=:code AND actor_employee_id=:actor")
                    .param("code", code).param("actor", Long.parseLong(employee.path("id").asString())).query(Long.class).single()).isEqualTo(2L);

            var race = shipmentSale(client, channel, "SHIP-ORDER-RACE");
            String raceReservation = race.path("reservationId").asString();
            assertError(shipRequest(operator, route, staffToken, "ship-key", raceReservation), 409, "IDEMPOTENCY_CONFLICT");
            var shipping = calls.submit(() -> shipRequest(operator, route, staffToken, "ship-race", raceReservation).statusCode());
            var cancel = calls.submit(() -> reservationRequest(client, "DELETE", reservationRoute + "/" + raceReservation,
                    channel, "cancel-race", null).statusCode());
            int shippingStatus = shipping.get();
            int cancelStatus = cancel.get();
            assertThat(List.of(shippingStatus, cancelStatus)).isIn(List.of(201, 409), List.of(409, 204));
            assertThat(saleStock("SHIP-WH", "SHIP-SKU-A")).containsExactly(shippingStatus == 201 ? 16 : 18, 0);
            assertThat(saleStock("SHIP-WH", "SHIP-SKU-B")).containsExactly(shippingStatus == 201 ? 14 : 17, 0);
            var raceSale = body(channelGet(client, "/api/v1/sales/" + race.path("saleId").asString(), channel));
            assertThat(raceSale.path("status").asString()).isEqualTo(shippingStatus == 201 ? "SHIPPED" : "CANCELLED");

            jdbc.sql("""
                    UPDATE employee SET location_id=(SELECT id FROM location WHERE code='SHIP-OTHER') WHERE id=:id
                    """).param("id", Long.parseLong(employee.path("id").asString())).update();
            assertError(operator.send("GET", route + "/" + code, null, null), 404, "NOT_FOUND");
            assertError(shipRequest(operator, route, staffToken, "ship-retry", reservationId), 403, "FORBIDDEN");
        }
    }

    private JsonNode shipmentSale(HttpClient client, String token, String order) throws Exception {
        var reserved = reservationRequest(client, "POST", "/api/v1/inventory-reservations", token, order, Map.of(
                "reservationRequestId", "REQ-" + order, "externalTransactionId", order, "locationId", "SHIP-WH",
                "items", List.of(Map.of("skuId", "SHIP-SKU-A", "quantity", 2), Map.of("skuId", "SHIP-SKU-B", "quantity", 3))));
        assertThat(reserved.statusCode()).isEqualTo(201);
        String reservation = body(reserved).path("reservationId").asString();
        var paid = reservationRequest(client, "POST", "/api/v1/sales", token, order,
                saleRequest(order, reservation, "SHIP-WH",
                        List.of(saleLine("ITEM-A", "SHIP-SKU-A", 2), saleLine("ITEM-B", "SHIP-SKU-B", 3))));
        assertThat(paid.statusCode()).isEqualTo(201);
        return body(paid);
    }

    private HttpResponse<String> shipRequest(Browser browser, String route, String csrf, String key, String reservation)
            throws Exception {
        return browser.send("POST", route, csrf, json.writeValueAsString(Map.of("reservationId", reservation)), key);
    }

    // 직원 권한, 다품목 초안, 원장 잔량, 멱등 키와 발주 요청 ID의 중복 방지를 검증한다.
    @Test
    void createsAndReadsPurchaseDraftsOnlyForActivePurchasers() throws Exception {
        jdbc.sql("""
                INSERT INTO supplier (code,name,active) VALUES
                    ('PUR-TEST','발주 검증 거래처',true),('PUR-INACTIVE','비활성 거래처',false)
                """).update();
        long supplier = jdbc.sql("SELECT id FROM supplier WHERE code='PUR-TEST'").query(Long.class).single();
        long inactive = jdbc.sql("SELECT id FROM supplier WHERE code='PUR-INACTIVE'").query(Long.class).single();
        jdbc.sql("INSERT INTO category (code,name) VALUES ('PUR-CAT','발주 검증 분류')").update();
        jdbc.sql("""
                INSERT INTO product (name,category_id) SELECT '발주 검증 상품',id FROM category WHERE code='PUR-CAT'
                """).update();
        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price)
                SELECT p.id,sku.code,'네이비','M',300,500 FROM product p
                CROSS JOIN (SELECT 'PUR-SKU-A' AS code UNION ALL SELECT 'PUR-SKU-B') sku
                WHERE p.name='발주 검증 상품'
                """).update();

        try (var admin = new Browser(); var buyer = new Browser(); var member = new Browser();
             var anonymous = new Browser(); var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            String adminToken = loginAdmin(admin);
            var buyerStaff = created(admin, ADMIN_PATH, adminToken,
                    Map.of("employeeCode", "PUR-BUYER", "name", "구매 담당자"));
            String buyerId = buyerStaff.path("id").asString();
            String employeePath = ADMIN_PATH + "/" + buyerId;
            assertThat(write(admin, "POST", employeePath + "/account", adminToken,
                    Map.of("loginId", "purchase-buyer", "password", PASSWORD)).statusCode()).isEqualTo(201);
            var role = jdbc.sql("SELECT id FROM `role` WHERE code='PURCHASE_OPERATOR'").query(Long.class).single();
            assertThat(write(admin, "PUT", employeePath + "/roles", adminToken,
                    Map.of("roleIds", List.of(role.toString()))).statusCode()).isEqualTo(200);
            assertThat(login(buyer, csrf(buyer), "purchase-buyer", PASSWORD).statusCode()).isEqualTo(200);
            assertThat(login(member, csrf(member), "staff", PASSWORD).statusCode()).isEqualTo(200);
            String buyerToken = csrf(buyer);
            String route = "/api/v1/purchase-orders";

            var items = List.of(Map.of("skuId", "PUR-SKU-B", "quantity", 4, "unitCost", "2500"),
                    Map.of("skuId", "PUR-SKU-A", "quantity", 3, "unitCost", "0"));
            var valid = Map.of("purchaseRequestId", "PUR-REQ-001", "supplierId", Long.toString(supplier), "items", items);
            String payload = json.writeValueAsString(valid);
            assertError(anonymous.send("GET", route, null, null), 401, "UNAUTHENTICATED");
            assertError(member.send("POST", route, csrf(member), payload, "staff"), 403, "FORBIDDEN");
            assertError(buyer.send("POST", route, null, payload, "csrf"), 403, "CSRF_INVALID");
            assertError(buyer.send("POST", route, buyerToken, payload), 400, "VALIDATION_FAILED");
            var invalidSupplier = Map.of("purchaseRequestId", "PUR-REQ-INACTIVE", "supplierId", Long.toString(inactive), "items", items);
            assertError(buyer.send("POST", route, buyerToken, json.writeValueAsString(invalidSupplier), "inactive"),
                    409, "STATE_CONFLICT");
            var invalidSku = Map.of("purchaseRequestId", "PUR-REQ-MISSING", "supplierId", Long.toString(supplier), "items",
                    List.of(items.get(0), Map.of("skuId", "PUR-SKU-MISSING", "quantity", 1, "unitCost", "100")));
            assertError(buyer.send("POST", route, buyerToken, json.writeValueAsString(invalidSku), "missing-sku"),
                    409, "STATE_CONFLICT");
            assertThat(readCatalog(buyer, route + "?supplierId=" + supplier).path("items").size()).isZero();

            // 서로 다른 HTTP 멱등 키로 동시에 전달한 같은 초안도 한 건만 남는다.
            var first = calls.submit(() -> buyer.send("POST", route, buyerToken, payload, "pur-first"));
            var retry = calls.submit(() -> buyer.send("POST", route, buyerToken, payload, "pur-second"));
            var created = first.get();
            var replay = retry.get();
            assertThat(List.of(created.statusCode(), replay.statusCode())).containsExactly(201, 201);
            var draft = body(created);
            String code = draft.path("purchaseOrderId").asString();
            assertThat(body(replay).path("purchaseOrderId").asString()).isEqualTo(code);
            var reverse = Map.of("purchaseRequestId", "PUR-REQ-001", "supplierId", Long.toString(supplier), "items", items.reversed());
            assertThat(body(buyer.send("POST", route, buyerToken, json.writeValueAsString(reverse), "pur-first"))
                    .path("purchaseOrderId").asString()).isEqualTo(code);
            var different = Map.of("purchaseRequestId", "PUR-REQ-001", "supplierId", Long.toString(supplier),
                    "items", List.of(items.get(0)));
            assertError(buyer.send("POST", route, buyerToken, json.writeValueAsString(different), "pur-third"),
                    409, "IDEMPOTENCY_CONFLICT");

            var detail = readCatalog(buyer, route + "/" + code);
            assertThat(detail.path("status").asString()).isEqualTo("DRAFT");
            assertThat(detail.path("requestedBy").asString()).isEqualTo(buyerId);
            assertThat(detail.path("approvedBy").isNull()).isTrue();
            assertThat(detail.path("items").size()).isEqualTo(2);
            var firstItem = detail.path("items").get(0);
            assertThat(firstItem.path("skuId").asString()).isEqualTo("PUR-SKU-A");
            assertThat(firstItem.path("remainingQuantity").asInt()).isEqualTo(3);
            assertThat(firstItem.path("receivedQuantity").asInt()).isZero();
            assertThat(firstItem.path("cancelledQuantity").asInt()).isZero();
            assertThat(detail.path("items").get(1).path("unitCost").asString()).isEqualTo("2500");
            assertThat(readCatalog(buyer, route + "?status=DRAFT&size=1&supplierId=" + supplier).path("items").size()).isEqualTo(1);
            assertThat(readCatalog(buyer, route + "?status=CONFIRMED&supplierId=" + supplier).path("items").size()).isZero();
            assertError(buyer.send("GET", route + "?status=MADE_UP", null, null), 400, "VALIDATION_FAILED");
            assertError(buyer.send("GET", route + "/PO-NOT-FOUND", null, null), 404, "NOT_FOUND");
            assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE operation='PURCHASE_CREATE' AND target_identifier=:code")
                    .param("code", code).query(Long.class).single()).isEqualTo(1L);

            // 초안 편집 후 승인 권한을 가진 본인과 별도 승인자를 구분한다.
            var edited = write(buyer, "PATCH", route + "/" + code, buyerToken, Map.of("items",
                    List.of(Map.of("skuId", "PUR-SKU-A", "quantity", 10, "unitCost", "120"))));
            assertThat(edited.statusCode()).isEqualTo(200);
            assertThat(body(edited).path("items").get(0).path("remainingQuantity").asInt()).isEqualTo(10);
            var approvalRole = jdbc.sql("SELECT id FROM `role` WHERE code='PURCHASE_APPROVER'").query(Long.class).single();
            assertThat(write(admin, "PUT", employeePath + "/roles", adminToken,
                    Map.of("roleIds", List.of(role.toString(), approvalRole.toString()))).statusCode()).isEqualTo(200);
            assertThat(login(buyer, csrf(buyer), "purchase-buyer", PASSWORD).statusCode()).isEqualTo(200);
            String workflowToken = csrf(buyer);
            String approvalPath = route + "/" + code + "/actions";

            try (var approver = new Browser()) {
                var approvalEmployee = created(admin, ADMIN_PATH, adminToken,
                        Map.of("employeeCode", "PUR-APPROVER", "name", "발주 승인 담당자"));
                String approvalId = approvalEmployee.path("id").asString();
                var approvalEmployeePath = ADMIN_PATH + "/" + approvalId;
                assertThat(write(admin, "POST", approvalEmployeePath + "/account", adminToken,
                        Map.of("loginId", "purchase-approver", "password", PASSWORD)).statusCode()).isEqualTo(201);
                assertThat(write(admin, "PUT", approvalEmployeePath + "/roles", adminToken,
                        Map.of("roleIds", List.of(approvalRole.toString()))).statusCode()).isEqualTo(200);
                assertThat(login(approver, csrf(approver), "purchase-approver", PASSWORD).statusCode()).isEqualTo(200);
                String approverToken = csrf(approver);
                assertError(purchaseAction(approver, approvalPath, approverToken, "users-submit", "SUBMIT", null),
                        403, "FORBIDDEN");
                assertError(purchaseAction(buyer, approvalPath, workflowToken, "draft-confirm", "CONFIRM", null),
                        409, "STATE_CONFLICT");
                var submitted = purchaseAction(buyer, approvalPath, workflowToken, "submit", "SUBMIT", null);
                assertThat(body(submitted).path("status").asString()).isEqualTo("SUBMITTED");
                // 승인 전용 직원은 판단할 대기 문서만 조회할 수 있다.
                assertThat(readCatalog(approver, route + "/" + code).path("status").asString()).isEqualTo("SUBMITTED");
                assertThat(readCatalog(approver, route + "?status=DRAFT").path("items").size()).isZero();
                assertError(write(buyer, "PATCH", route + "/" + code, workflowToken, Map.of()), 409, "STATE_CONFLICT");
                assertError(purchaseAction(buyer, approvalPath, workflowToken, "self-approve", "APPROVE", null),
                        403, "FORBIDDEN");
                assertError(purchaseAction(member, approvalPath, csrf(member), "member-approve", "APPROVE", null),
                        403, "FORBIDDEN");

                // 두 승인 요청은 경쟁하지만 승인 상태와 감사 기록은 한 번만 반영한다.
                var approvalsOne = calls.submit(() -> purchaseAction(approver, approvalPath, approverToken,
                        "approve-1", "APPROVE", "구매 자료 확인"));
                var approvalsTwo = calls.submit(() -> purchaseAction(approver, approvalPath, approverToken,
                        "approve-2", "APPROVE", "구매 자료 확인"));
                var one = approvalsOne.get();
                var two = approvalsTwo.get();
                assertThat(List.of(one.statusCode(), two.statusCode())).containsExactlyInAnyOrder(200, 409);
                var approved = body(one.statusCode() == 200 ? one : two);
                assertThat(approved.path("approvedBy").asString()).isEqualTo(approvalId);
                assertError(approver.send("GET", route + "/" + code, null, null), 404, "NOT_FOUND");
                String winningKey = one.statusCode() == 200 ? "approve-1" : "approve-2";
                assertThat(body(purchaseAction(approver, approvalPath, approverToken, winningKey, "APPROVE", "구매 자료 확인"))
                        .path("status").asString()).isEqualTo("APPROVED");
                assertThat(body(purchaseAction(buyer, approvalPath, workflowToken, "confirm", "CONFIRM", null))
                        .path("status").asString()).isEqualTo("CONFIRMED");

                // 이미 입고된 네 개와 실제 입고 행을 보존하고 잔량 여섯 개만 취소한다.
                jdbc.sql("UPDATE purchase_order SET status='PARTIALLY_RECEIVED' WHERE order_number=:code")
                        .param("code", code).update();
                jdbc.sql("""
                        UPDATE purchase_order_item i JOIN purchase_order o ON o.id=i.purchase_order_id
                        SET i.received_quantity=4 WHERE o.order_number=:code
                        """).param("code", code).update();
                jdbc.sql("""
                        INSERT INTO inbound (receipt_number,purchase_order_id,location_id,status,confirmed_at)
                        SELECT 'PUR-PARTIAL-RECEIPT',o.id,l.id,'CONFIRMED',UTC_TIMESTAMP(6)
                        FROM purchase_order o CROSS JOIN location l WHERE o.order_number=:code AND l.code='HQ'
                        """).param("code", code).update();
                jdbc.sql("""
                        INSERT INTO inbound_item (inbound_id,purchase_order_item_id,quantity)
                        SELECT b.id,i.id,4 FROM inbound b JOIN purchase_order_item i ON i.purchase_order_id=b.purchase_order_id
                        WHERE b.receipt_number='PUR-PARTIAL-RECEIPT'
                        """).update();
                var cancelled = body(purchaseAction(buyer, approvalPath, workflowToken, "cancel-remaining",
                        "CANCEL_REMAINDER", "잔량 미납"));
                var line = cancelled.path("items").get(0);
                assertThat(cancelled.path("status").asString()).isEqualTo("REMAINDER_CANCELLED");
                assertThat(line.path("receivedQuantity").asInt()).isEqualTo(4);
                assertThat(line.path("cancelledQuantity").asInt()).isEqualTo(6);
                assertThat(line.path("remainingQuantity").asInt()).isZero();
                assertThat(jdbc.sql("""
                        SELECT i.quantity FROM inbound_item i JOIN inbound b ON b.id=i.inbound_id
                        WHERE b.receipt_number='PUR-PARTIAL-RECEIPT'
                        """).query(Integer.class).single()).isEqualTo(4);

                var rejectedInput = Map.of("purchaseRequestId", "PUR-REQ-REJECT", "supplierId", Long.toString(supplier), "items", items);
                var rejectDraft = buyer.send("POST", route, workflowToken, json.writeValueAsString(rejectedInput), "create-reject");
                assertThat(rejectDraft.statusCode()).isEqualTo(201);
                String rejectedCode = body(rejectDraft).path("purchaseOrderId").asString();
                String rejectedPath = route + "/" + rejectedCode + "/actions";
                assertThat(purchaseAction(buyer, rejectedPath, workflowToken, "submit-reject", "SUBMIT", null).statusCode()).isEqualTo(200);
                assertThat(body(purchaseAction(approver, rejectedPath, approverToken, "reject", "REJECT", "수량 검토 필요"))
                        .path("status").asString()).isEqualTo("REJECTED");
                assertError(purchaseAction(buyer, rejectedPath, workflowToken, "rejected-confirm", "CONFIRM", null),
                        409, "STATE_CONFLICT");
                assertThat(jdbc.sql("""
                        SELECT reason FROM audit_log WHERE operation='PURCHASE_REJECT' AND target_identifier=:code
                        """).param("code", rejectedCode).query(String.class).single()).isEqualTo("수량 검토 필요");
            }


            jdbc.sql("DELETE FROM employee_role WHERE employee_id=:employee")
                    .param("employee", Long.parseLong(buyerId)).update();
            assertError(buyer.send("GET", route + "/" + code, null, null), 403, "FORBIDDEN");
        }
    }

    private HttpResponse<String> purchaseAction(Browser browser, String route, String csrf, String key,
                                                String action, String reason) throws Exception {
        var input = reason == null ? Map.of("action", action) : Map.of("action", action, "reason", reason);
        return browser.send("POST", route, csrf, json.writeValueAsString(input), key);
    }


    // 실제 입고·발주·재고를 확인하고 취소와 전량 입고가 경합해도 잔량을 중복 반영하지 않음을 검증한다.
    @Test
    void receivesWholeOrPartialPurchaseOrdersAndSerializesCancellation() throws Exception {
        jdbc.sql("""
                INSERT INTO location (code,name,type) VALUES
                    ('REC-WH','입고 검증 창고','WAREHOUSE'),('REC-OTHER','다른 입고 창고','WAREHOUSE')
                """).update();
        jdbc.sql("INSERT INTO supplier (code,name) VALUES ('REC-SUP','입고 검증 거래처')").update();
        jdbc.sql("INSERT INTO category (code,name) VALUES ('REC-CAT','입고 검증 분류')").update();
        jdbc.sql("""
                INSERT INTO product (name,category_id) SELECT '입고 검증 상품',id FROM category WHERE code='REC-CAT'
                """).update();
        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price)
                SELECT p.id,sku.code,'네이비','M',300,500 FROM product p
                CROSS JOIN (SELECT 'REC-SKU-A' AS code UNION ALL SELECT 'REC-SKU-B') sku
                WHERE p.name='입고 검증 상품' ORDER BY sku.code
                """).update();

        try (var admin = new Browser(); var worker = new Browser(); var member = new Browser();
             var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            String adminToken = loginAdmin(admin);
            var staff = created(admin, ADMIN_PATH, adminToken,
                    Map.of("employeeCode", "REC-WORKER", "name", "입고 담당자", "locationId", "REC-WH"));
            String employeeId = staff.path("id").asString();
            String employeePath = ADMIN_PATH + "/" + employeeId;
            assertThat(write(admin, "POST", employeePath + "/account", adminToken,
                    Map.of("loginId", "receipt-worker", "password", PASSWORD)).statusCode()).isEqualTo(201);
            var roles = jdbc.sql("""
                    SELECT id FROM `role` WHERE code IN ('PURCHASE_OPERATOR','INVENTORY_OPERATOR')
                    """).query(Long.class).list().stream().map(Object::toString).toList();
            assertThat(write(admin, "PUT", employeePath + "/roles", adminToken, Map.of("roleIds", roles)).statusCode()).isEqualTo(200);
            assertThat(login(worker, csrf(worker), "receipt-worker", PASSWORD).statusCode()).isEqualTo(200);
            assertThat(login(member, csrf(member), "staff", PASSWORD).statusCode()).isEqualTo(200);
            String staffToken = csrf(worker);
            jdbc.sql("""
                    INSERT INTO purchase_order (order_number,supplier_id,status,requested_at,requested_by_employee_id)
                    SELECT orders.code,s.id,'CONFIRMED',UTC_TIMESTAMP(6),:employee FROM supplier s
                    CROSS JOIN (SELECT 'PO-REC-RACE' AS code UNION ALL SELECT 'PO-REC-FULL') orders WHERE s.code='REC-SUP'
                    """).param("employee", Long.parseLong(employeeId)).update();
            jdbc.sql("""
                    INSERT INTO purchase_order_item (purchase_order_id,product_variant_id,ordered_quantity,unit_cost)
                    SELECT o.id,v.id,IF(o.order_number='PO-REC-FULL',1,10),300
                    FROM purchase_order o CROSS JOIN product_variant v
                    WHERE (o.order_number='PO-REC-RACE' AND v.sku_code IN ('REC-SKU-A','REC-SKU-B'))
                       OR (o.order_number='PO-REC-FULL' AND v.sku_code='REC-SKU-A')
                    """).update();
            var items = jdbc.sql("""
                    SELECT i.id FROM purchase_order_item i JOIN purchase_order o ON o.id=i.purchase_order_id
                    JOIN product_variant v ON v.id=i.product_variant_id WHERE o.order_number='PO-REC-RACE' ORDER BY v.sku_code
                    """).query(Long.class).list().stream().map(Object::toString).toList();

            // 입고 화면에 필요한 잔량만 제공하고 매입단가와 거래처 정보는 제외한다.
            String lookup = "/api/v1/receipts/eligible-purchase-orders?purchaseOrderId=PO-REC-RACE";
            assertError(member.send("GET", lookup, null, null), 403, "FORBIDDEN");
            var eligible = readCatalog(worker, lookup).path("items").get(0);
            assertThat(eligible.path("purchaseOrderId").asString()).isEqualTo("PO-REC-RACE");
            assertThat(eligible.path("supplierId").isMissingNode()).isTrue();
            assertThat(eligible.path("items").get(0).path("unitCost").isMissingNode()).isTrue();
            assertThat(eligible.path("items").get(0).path("remainingQuantity").asInt()).isEqualTo(10);
            var valid = receiptPayload("REQ-REC-ONE", "PO-REC-RACE", "REC-WH", items, List.of(4, 2));
            assertError(worker.send("POST", "/api/v1/receipts", null, valid, "receipt-csrf"), 403, "CSRF_INVALID");
            assertError(member.send("POST", "/api/v1/receipts", csrf(member), valid, "receipt-member"), 403, "FORBIDDEN");
            assertError(worker.send("POST", "/api/v1/receipts", staffToken,
                    receiptPayload("REQ-REC-OTHER", "PO-REC-RACE", "REC-OTHER", items, List.of(4, 2)), "receipt-other"),
                    403, "FORBIDDEN");
            assertError(worker.send("POST", "/api/v1/receipts", staffToken,
                    receiptPayload("REQ-REC-EXCESS", "PO-REC-RACE", "REC-WH", items, List.of(4, 11)), "receipt-excess"),
                    409, "STATE_CONFLICT");
            assertThat(readCatalog(worker, "/api/v1/receipts?purchaseOrderId=PO-REC-RACE").path("items").size()).isZero();
            assertThat(jdbc.sql("""
                    SELECT COUNT(*) FROM inventory i JOIN location l ON l.id=i.location_id WHERE l.code='REC-WH'
                    """).query(Long.class).single()).isZero();

            var first = worker.send("POST", "/api/v1/receipts", staffToken, valid, "receiving-first");
            assertThat(first.statusCode()).isEqualTo(201);
            String code = body(first).path("receiptId").asString();
            assertThat(body(worker.send("POST", "/api/v1/receipts", staffToken, valid, "receiving-second"))
                    .path("receiptId").asString()).isEqualTo(code);
            assertThat(saleStock("REC-WH", "REC-SKU-A")).containsExactly(4, 0);
            assertThat(saleStock("REC-WH", "REC-SKU-B")).containsExactly(2, 0);
            assertThat(readCatalog(worker, "/api/v1/receipts/" + code).path("items").size()).isEqualTo(2);
            assertThat(jdbc.sql("""
                    SELECT COUNT(*) FROM inventory_history
                    WHERE reference_id=:code AND actor_employee_id=:employee AND on_hand_after>on_hand_before
                    """).param("code", code).param("employee", Long.parseLong(employeeId)).query(Long.class).single()).isEqualTo(2L);
            assertThat(readCatalog(worker, "/api/v1/purchase-orders/PO-REC-RACE").path("status").asString())
                    .isEqualTo("PARTIALLY_RECEIVED");

            String remaining = receiptPayload("REQ-REC-RACE", "PO-REC-RACE", "REC-WH", items, List.of(6, 8));
            var receiving = calls.submit(() -> worker.send("POST", "/api/v1/receipts", staffToken, remaining, "receiving-race"));
            var cancel = calls.submit(() -> purchaseAction(worker, "/api/v1/purchase-orders/PO-REC-RACE/actions",
                    staffToken, "cancel-receipt-race", "CANCEL_REMAINDER", null));
            int receiveStatus = receiving.get().statusCode();
            int cancelStatus = cancel.get().statusCode();
            assertThat(List.of(receiveStatus, cancelStatus)).isIn(List.of(201, 409), List.of(409, 200));
            var order = readCatalog(worker, "/api/v1/purchase-orders/PO-REC-RACE");
            assertThat(order.path("status").asString()).isEqualTo(receiveStatus == 201 ? "RECEIVED" : "REMAINDER_CANCELLED");
            assertThat(order.path("items").get(0).path("remainingQuantity").asInt()).isZero();
            assertThat(saleStock("REC-WH", "REC-SKU-A")).containsExactly(receiveStatus == 201 ? 10 : 4, 0);

            var fullItem = readCatalog(worker, "/api/v1/purchase-orders/PO-REC-FULL").path("items").get(0)
                    .path("purchaseItemId").asString();
            var full = receiptPayload("REQ-REC-FULL", "PO-REC-FULL", "REC-WH", List.of(fullItem), List.of(1));
            assertThat(worker.send("POST", "/api/v1/receipts", staffToken, full, "receiving-full").statusCode()).isEqualTo(201);
            assertThat(readCatalog(worker, "/api/v1/purchase-orders/PO-REC-FULL").path("status").asString()).isEqualTo("RECEIVED");
            assertError(worker.send("GET", "/api/v1/receipts?locationId=REC-OTHER", null, null), 403, "FORBIDDEN");
        }
    }

    private String receiptPayload(String request, String order, String location, List<String> itemIds, List<Integer> quantities) {
        var items = java.util.stream.IntStream.range(0, itemIds.size())
                .mapToObj(index -> Map.of("purchaseItemId", itemIds.get(index), "quantity", quantities.get(index))).toList();
        return json.writeValueAsString(Map.of("receiptRequestId", request, "purchaseOrderId", order,
                "locationId", location, "items", items));
    }

    // 출발·도착 장소의 조회 범위와 승인자 분리를 실제 요청에서 확인한다.
    @Test
    void requestsAndDecidesTransfersWithoutReservingStock() throws Exception {
        jdbc.sql("""
                INSERT INTO location (code,name,type) VALUES
                    ('TR-WH','이동 물류센터','WAREHOUSE'),('TR-STORE','받는 매장','STORE'),('TR-OTHER','다른 매장','STORE')
                """).update();
        jdbc.sql("INSERT INTO category (code,name) VALUES ('TR-CAT','이동 검증 분류')").update();
        jdbc.sql("""
                INSERT INTO product (name,category_id) SELECT '이동 검증 상품',id FROM category WHERE code='TR-CAT'
                """).update();
        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price)
                SELECT id,'TR-SKU','블랙','M',300,500 FROM product WHERE name='이동 검증 상품'
                """).update();
        jdbc.sql("""
                INSERT INTO inventory (product_variant_id,location_id,on_hand_quantity,reserved_quantity)
                SELECT v.id,l.id,5,1 FROM product_variant v CROSS JOIN location l
                WHERE v.sku_code='TR-SKU' AND l.code='TR-WH'
                """).update();

        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price)
                SELECT id,'TR-SKU-Z','블랙','L',300,500 FROM product WHERE name='이동 검증 상품'
                """).update();
        jdbc.sql("""
                INSERT INTO inventory (product_variant_id,location_id,on_hand_quantity,reserved_quantity)
                SELECT v.id,l.id,3,1 FROM product_variant v CROSS JOIN location l
                WHERE v.sku_code='TR-SKU-Z' AND l.code='TR-WH'
                """).update();


        try (var admin = new Browser(); var worker = new Browser(); var approver = new Browser();
             var receiver = new Browser(); var outsider = new Browser(); var destinationReviewer = new Browser();
             var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            String adminToken = loginAdmin(admin);
            var inventoryRole = jdbc.sql("SELECT id FROM `role` WHERE code='INVENTORY_OPERATOR'").query(Long.class).single().toString();
            var approvalRole = jdbc.sql("SELECT id FROM `role` WHERE code='TRANSFER_APPROVER'").query(Long.class).single().toString();
            var workerId = transferEmployee(admin, adminToken, worker, "transfer-worker", "TR-WH", List.of(inventoryRole, approvalRole));
            var approverId = transferEmployee(admin, adminToken, approver, "transfer-reviewer", "TR-WH", List.of(approvalRole));
            transferEmployee(admin, adminToken, receiver, "transfer-receiver", "TR-STORE", List.of(inventoryRole, approvalRole));
            String destinationApproverId = transferEmployee(admin, adminToken, destinationReviewer,
                    "transfer-dest-reviewer", "TR-STORE", List.of(approvalRole));
            String destinationToken = csrf(destinationReviewer);
            transferEmployee(admin, adminToken, outsider, "transfer-outsider", "TR-OTHER", List.of(approvalRole));
            String workerToken = csrf(worker);
            String reviewerToken = csrf(approver);
            String route = "/api/v1/stock-transfers";
            var items = List.of(Map.of("skuId", "TR-SKU", "quantity", 4), Map.of("skuId", "TR-SKU-Z", "quantity", 2));
            var request = Map.of("transferRequestId", "TR-REQ-1", "sourceLocationId", "TR-WH",
                    "destinationLocationId", "TR-STORE", "items", items);
            String payload = json.writeValueAsString(request);
            assertError(worker.send("POST", route, null, payload, "transfer-csrf"), 403, "CSRF_INVALID");
            assertError(receiver.send("POST", route, csrf(receiver), payload, "wrong-source"), 403, "FORBIDDEN");
            var created = worker.send("POST", route, workerToken, payload, "transfer-create");
            assertThat(created.statusCode()).isEqualTo(201);
            var record = body(created);
            String code = record.path("transferId").asString();
            assertThat(record.path("requestedBy").asString()).isEqualTo(workerId);
            assertThat(body(worker.send("POST", route, workerToken, payload, "transfer-new-key"))
                    .path("transferId").asString()).isEqualTo(code);
            var changed = new java.util.HashMap<String, Object>(request);
            changed.put("items", List.of(Map.of("skuId", "TR-SKU", "quantity", 2)));
            assertError(worker.send("POST", route, workerToken, json.writeValueAsString(changed), "transfer-contradiction"),
                    409, "IDEMPOTENCY_CONFLICT");
            assertThat(readCatalog(receiver, route + "?locationId=TR-STORE&status=REQUESTED").path("items").size()).isEqualTo(1);
            assertThat(readCatalog(approver, route + "/" + code).path("status").asString()).isEqualTo("REQUESTED");
            assertError(approver.send("GET", "/api/v1/admin/inventories", null, null), 403, "FORBIDDEN");
            assertError(outsider.send("GET", route + "/" + code, null, null), 404, "NOT_FOUND");

            String action = route + "/" + code + "/decisions";
            String approval = json.writeValueAsString(Map.of("action", "APPROVE", "reason", "이동 요청 확인"));
            assertError(worker.send("POST", action, workerToken, approval, "self-approval"), 403, "FORBIDDEN");
            assertError(outsider.send("POST", action, csrf(outsider), approval, "foreign-approval"), 404, "NOT_FOUND");
            var first = calls.submit(() -> approver.send("POST", action, reviewerToken, approval, "approve-1"));
            var second = calls.submit(() -> approver.send("POST", action, reviewerToken, approval, "approve-2"));
            var one = first.get();
            var two = second.get();
            assertThat(List.of(one.statusCode(), two.statusCode())).containsExactlyInAnyOrder(200, 409);
            var approved = body(one.statusCode() == 200 ? one : two);
            assertThat(approved.path("approvedBy").asString()).isEqualTo(approverId);
            assertThat(approved.path("status").asString()).isEqualTo("APPROVED");
            assertThat(approved.path("items").get(0).path("inTransitQuantity").asInt()).isZero();
            assertThat(saleStock("TR-WH", "TR-SKU")).containsExactly(5, 1);
            assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE operation='TRANSFER_APPROVE' AND target_identifier=:id")
                    .param("id", code).query(Long.class).single()).isEqualTo(1L);

            // 두 번째 품목의 재고가 부족하면 앞 품목과 출고 이력이 모두 롤백된다.
            String dispatchPath = route + "/" + code + "/dispatches";
            String dispatchBody = json.writeValueAsString(Map.of("items", items));
            assertError(approver.send("POST", dispatchPath, reviewerToken, dispatchBody, "no-dispatch-permission"), 403, "FORBIDDEN");
            assertError(receiver.send("POST", dispatchPath, csrf(receiver), dispatchBody, "wrong-dispatch-site"), 404, "NOT_FOUND");
            // 승인 이후의 새 예약도 출고 시점의 가용량 계산에 포함한다.
            var shop = serviceJwtTokens.issue("transfer-verification-shop", List.of("reservations:read", "reservations:write"),
                    List.of("TR-WH"), "SHOP");
            String channelRoute = "/api/v1/inventory-reservations";
            try (var client = HttpClient.newHttpClient()) {
                var lateReservation = reservationRequest(client, "POST", channelRoute, shop, "reserve-after-approval",
                        Map.of("reservationRequestId", "TR-LATE-RSV", "externalTransactionId", "TR-LATE-ORDER",
                                "locationId", "TR-WH", "items", List.of(Map.of("skuId", "TR-SKU-Z", "quantity", 2))));
                assertThat(lateReservation.statusCode()).isEqualTo(201);
                String reservedId = body(lateReservation).path("reservationId").asString();
                assertError(worker.send("POST", dispatchPath, workerToken, dispatchBody, "dispatch-retry"),
                        409, "INSUFFICIENT_STOCK");
                assertThat(saleStock("TR-WH", "TR-SKU")).containsExactly(5, 1);
                assertThat(readCatalog(worker, route + "/" + code).path("status").asString()).isEqualTo("APPROVED");
                assertThat(jdbc.sql("SELECT COUNT(*) FROM inventory_history WHERE reference_id=:code")
                        .param("code", code).query(Long.class).single()).isZero();
                assertThat(reservationRequest(client, "DELETE", channelRoute + "/" + reservedId, shop,
                        "release-before-dispatch", null).statusCode()).isEqualTo(204);
            }


            var a = calls.submit(() -> worker.send("POST", dispatchPath, workerToken, dispatchBody, "dispatch-retry"));
            var b = calls.submit(() -> worker.send("POST", dispatchPath, workerToken, dispatchBody, "dispatch-parallel"));
            var response = a.get();
            assertThat(List.of(response.statusCode(), b.get().statusCode())).containsExactly(200, 200);
            var departed = body(response);
            assertThat(departed.path("status").asString()).isEqualTo("IN_TRANSIT");
            assertThat(transferStockTotal("TR-SKU", code)).isEqualTo(5);
            assertThat(transferStockTotal("TR-SKU-Z", code)).isEqualTo(3);
            assertThat(departed.path("items").get(0).path("inTransitQuantity").asInt()).isEqualTo(4);
            assertThat(departed.path("items").get(1).path("inTransitQuantity").asInt()).isEqualTo(2);
            assertThat(saleStock("TR-WH", "TR-SKU")).containsExactly(1, 1);
            assertThat(saleStock("TR-WH", "TR-SKU-Z")).containsExactly(1, 1);
            assertThat(jdbc.sql("SELECT COUNT(*) FROM inventory_history WHERE reference_id=:code AND event_type='TRANSFER_DISPATCH'")
                    .param("code", code).query(Long.class).single()).isEqualTo(2L);
            assertThat(jdbc.sql("SELECT COUNT(*) FROM inventory i JOIN location l ON l.id=i.location_id WHERE l.code='TR-STORE'")
                    .query(Long.class).single()).isZero();

            // 응답 캐시가 제거됐어도 이동 헤더의 확정 해시로 출고를 다시 반영하지 않는다.
            jdbc.sql("DELETE FROM idempotency_record WHERE operation='TRANSFER_DISPATCH' AND source_system=:actor")
                    .param("actor", "ERP_STAFF_" + workerId).update();
            assertThat(worker.send("POST", dispatchPath, workerToken, dispatchBody, "dispatch-recovered").statusCode()).isEqualTo(200);
            String differentDispatch = json.writeValueAsString(Map.of("items", List.of(Map.of("skuId", "TR-SKU", "quantity", 2))));
            assertError(worker.send("POST", dispatchPath, workerToken, differentDispatch, "dispatch-different"),
                    409, "IDEMPOTENCY_CONFLICT");
            assertThat(saleStock("TR-WH", "TR-SKU")).containsExactly(1, 1);


            // 일부만 도착하면 남은 수량을 유지하고 다른 직원의 재전송에도 재고를 한 번만 증가시킨다.
            String arrivalPath = route + "/" + code + "/receipts";
            String receivingToken = csrf(receiver);
            String partial = json.writeValueAsString(Map.of("arrivalRequestId", "TR-ARR-1",
                    "items", List.of(Map.of("skuId", "TR-SKU", "observedQuantity", 2),
                            Map.of("skuId", "TR-SKU-Z", "observedQuantity", 2))));
            assertError(worker.send("POST", arrivalPath, workerToken, partial, "wrong-arrival-site"), 404, "NOT_FOUND");
            var arrivalOne = calls.submit(() -> receiver.send("POST", arrivalPath, receivingToken, partial, "first-arrival"));
            var arrivalTwo = calls.submit(() -> receiver.send("POST", arrivalPath, receivingToken, partial, "parallel-arrival"));
            var firstArrival = arrivalOne.get();
            assertThat(List.of(firstArrival.statusCode(), arrivalTwo.get().statusCode())).containsExactly(200, 200);
            assertThat(transferStockTotal("TR-SKU", code)).isEqualTo(5);
            assertThat(transferStockTotal("TR-SKU-Z", code)).isEqualTo(3);
            var firstReceipt = body(firstArrival);
            assertThat(firstReceipt.path("status").asString()).isEqualTo("IN_TRANSIT");
            assertThat(firstReceipt.path("items").get(0).path("inTransitQuantity").asInt()).isEqualTo(2);
            assertThat(firstReceipt.path("items").get(1).path("inTransitQuantity").asInt()).isZero();
            assertThat(receiver.send("POST", arrivalPath, receivingToken, partial, "first-arrival-again").statusCode()).isEqualTo(200);
            assertThat(saleStock("TR-STORE", "TR-SKU")).containsExactly(2, 0);
            String rest = json.writeValueAsString(Map.of("arrivalRequestId", "TR-ARR-DONE",
                    "items", List.of(Map.of("skuId", "TR-SKU", "observedQuantity", 2))));
            assertThat(body(receiver.send("POST", arrivalPath, receivingToken, rest, "arrival-done"))
                    .path("status").asString()).isEqualTo("COMPLETED");

            jdbc.sql("""
                    UPDATE inventory i JOIN product_variant v ON v.id=i.product_variant_id
                    JOIN location l ON l.id=i.location_id SET i.on_hand_quantity=3
                    WHERE l.code='TR-WH' AND v.sku_code='TR-SKU'
                    """).update();
            changed.put("transferRequestId", "TR-REQ-EXCESS");
            var excessRequest = worker.send("POST", route, workerToken, json.writeValueAsString(changed), "request-excess");
            assertThat(excessRequest.statusCode()).isEqualTo(201);
            String excessCode = body(excessRequest).path("transferId").asString();
            String excessPath = route + "/" + excessCode;
            assertThat(approver.send("POST", excessPath + "/decisions", reviewerToken, approval, "approve-excess").statusCode())
                    .isEqualTo(200);
            String dispatchExcess = json.writeValueAsString(Map.of("items", List.of(Map.of("skuId", "TR-SKU", "quantity", 2))));
            assertThat(worker.send("POST", excessPath + "/dispatches", workerToken, dispatchExcess, "dispatch-excess").statusCode())
                    .isEqualTo(200);
            String excess = json.writeValueAsString(Map.of("arrivalRequestId", "TR-ARR-EXCESS",
                    "items", List.of(Map.of("skuId", "TR-SKU", "observedQuantity", 3))));
            var excessReceipt = receiver.send("POST", excessPath + "/receipts", receivingToken, excess, "arrival-excess");
            assertThat(excessReceipt.statusCode()).isEqualTo(200);
            assertThat(body(excessReceipt).path("status").asString()).isEqualTo("EXCEPTION");
            assertThat(saleStock("TR-STORE", "TR-SKU")).containsExactly(6, 0);
            assertThat(jdbc.sql("""
                    SELECT e.observed_quantity-e.confirmed_quantity FROM stock_transfer_event e
                    JOIN stock_transfer_item ti ON ti.id=e.transfer_item_id JOIN stock_transfer t ON t.id=ti.stock_transfer_id
                    WHERE t.transfer_number=:code AND e.event_type='ARRIVAL'
                    """).param("code", excessCode).query(Integer.class).single()).isEqualTo(1);


            // 초과분은 현재 도착지의 다른 승인자가 결정하고 승인 수량만 재고에 증가한다.
            String exceptionsRoute = excessPath + "/exceptions";
            var exception = Map.of("exceptionRequestId", "TR-EX-1", "skuId", "TR-SKU", "type", "EXCESS_ADJUSTMENT",
                    "quantity", 1, "reason", "이동 초과분 확인");
            String exceptionJson = json.writeValueAsString(exception);
            var exceptionResult = receiver.send("POST", exceptionsRoute, receivingToken, exceptionJson, "excess-request");
            assertThat(exceptionResult.statusCode()).isEqualTo(201);
            String exceptionId = body(exceptionResult).path("exceptionId").asString();
            assertThat(readCatalog(worker, exceptionsRoute).path("items").size()).isEqualTo(1);
            assertThat(body(receiver.send("POST", exceptionsRoute, receivingToken, exceptionJson, "excess-retry"))
                    .path("exceptionId").asString()).isEqualTo(exceptionId);
            String exceptionDecision = exceptionsRoute + "/" + exceptionId + "/decisions";
            assertError(receiver.send("POST", exceptionDecision, receivingToken, approval, "self-excess"), 403, "FORBIDDEN");
            assertError(approver.send("POST", exceptionDecision, reviewerToken, approval, "source-excess"), 404, "NOT_FOUND");
            var approvedExtra = destinationReviewer.send("POST", exceptionDecision, destinationToken, approval, "excess-approve");
            assertThat(approvedExtra.statusCode()).isEqualTo(200);
            assertThat(body(approvedExtra).path("approvedBy").asString()).isEqualTo(destinationApproverId);
            assertThat(destinationReviewer.send("POST", exceptionDecision, destinationToken, approval, "excess-approve-again")
                    .statusCode()).isEqualTo(200);
            assertThat(readCatalog(receiver, excessPath).path("status").asString()).isEqualTo("COMPLETED");
            assertThat(saleStock("TR-STORE", "TR-SKU")).containsExactly(7, 0);
            assertThat(readCatalog(receiver, excessPath).path("items").get(0).path("receivedQuantity").asInt()).isEqualTo(2);

            jdbc.sql("""
                    UPDATE inventory i JOIN product_variant v ON v.id=i.product_variant_id
                    JOIN location l ON l.id=i.location_id SET i.on_hand_quantity=3
                    WHERE l.code='TR-WH' AND v.sku_code='TR-SKU'
                    """).update();
            changed.put("transferRequestId", "TR-REQ-LOSS");
            var lossRequest = worker.send("POST", route, workerToken, json.writeValueAsString(changed), "request-loss");
            assertThat(lossRequest.statusCode()).isEqualTo(201);
            String lossPath = route + "/" + body(lossRequest).path("transferId").asString();
            assertThat(approver.send("POST", lossPath + "/decisions", reviewerToken, approval, "approve-loss-move").statusCode())
                    .isEqualTo(200);
            assertThat(worker.send("POST", lossPath + "/dispatches", workerToken, dispatchExcess, "dispatch-loss").statusCode())
                    .isEqualTo(200);
            var loss = Map.of("exceptionRequestId", "TR-LOSS1", "skuId", "TR-SKU", "type", "TRANSIT_LOSS",
                    "quantity", 2, "reason", "도착 중 분실");
            var openLoss = receiver.send("POST", lossPath + "/exceptions", receivingToken, json.writeValueAsString(loss), "loss-request");
            assertThat(openLoss.statusCode()).isEqualTo(201);
            var duplicateLoss = new java.util.HashMap<String, Object>(loss);
            duplicateLoss.put("exceptionRequestId", "TR-LOSS2");
            var otherLoss = receiver.send("POST", lossPath + "/exceptions", receivingToken, json.writeValueAsString(duplicateLoss), "loss-pending");
            assertThat(otherLoss.statusCode()).isEqualTo(201);
            String lossDecision = lossPath + "/exceptions/" + body(openLoss).path("exceptionId").asString() + "/decisions";
            assertThat(destinationReviewer.send("POST", lossDecision, destinationToken, approval, "loss-approve").statusCode()).isEqualTo(200);
            String staleDecision = lossPath + "/exceptions/" + body(otherLoss).path("exceptionId").asString() + "/decisions";
            assertError(destinationReviewer.send("POST", staleDecision, destinationToken, approval, "stale-loss"), 409, "STATE_CONFLICT");
            var lossTransfer = readCatalog(receiver, lossPath);
            assertThat(lossTransfer.path("status").asString()).isEqualTo("COMPLETED");
            assertThat(lossTransfer.path("items").get(0).path("approvedLossQuantity").asInt()).isEqualTo(2);
            assertThat(saleStock("TR-STORE", "TR-SKU")).containsExactly(7, 0);


            changed.put("transferRequestId", "TR-REQ-REJECT");
            var rejectRecord = worker.send("POST", route, workerToken, json.writeValueAsString(changed), "request-rejection");
            assertThat(rejectRecord.statusCode()).isEqualTo(201);
            String rejectedCode = body(rejectRecord).path("transferId").asString();
            var rejected = approver.send("POST", route + "/" + rejectedCode + "/decisions", reviewerToken,
                    json.writeValueAsString(Map.of("action", "REJECT", "reason", "매장 일정 확인")), "reject");
            assertThat(rejected.statusCode()).isEqualTo(200);
            assertThat(body(rejected).path("status").asString()).isEqualTo("REJECTED");
        }
    }

    private long transferStockTotal(String sku, String transfer) {
        return jdbc.sql("""
                SELECT
                    COALESCE((SELECT SUM(i.on_hand_quantity)
                              FROM inventory i JOIN product_variant v ON v.id=i.product_variant_id
                              JOIN location l ON l.id=i.location_id WHERE v.sku_code=:sku AND l.code IN ('TR-WH','TR-STORE')),0)
                    + COALESCE((SELECT SUM(i.shipped_quantity-i.received_quantity-i.approved_loss_quantity)
                                FROM stock_transfer_item i JOIN stock_transfer t ON t.id=i.stock_transfer_id
                                JOIN product_variant v ON v.id=i.product_variant_id
                                WHERE v.sku_code=:sku AND t.transfer_number=:transfer),0)
                """).param("sku", sku).param("transfer", transfer).query(Long.class).single();
    }


    private String transferEmployee(Browser admin, String token, Browser staff, String loginId, String location, List<String> roles)
            throws Exception {
        var employee = created(admin, ADMIN_PATH, token, Map.of("employeeCode", loginId.toUpperCase(java.util.Locale.ROOT),
                "name", loginId, "locationId", location));
        String id = employee.path("id").asString();
        String path = ADMIN_PATH + "/" + id;
        assertThat(write(admin, "POST", path + "/account", token,
                Map.of("loginId", loginId, "password", PASSWORD)).statusCode()).isEqualTo(201);
        assertThat(write(admin, "PUT", path + "/roles", token, Map.of("roleIds", roles)).statusCode()).isEqualTo(200);
        assertThat(login(staff, csrf(staff), loginId, PASSWORD).statusCode()).isEqualTo(200);
        return id;
    }

    // 실사 등록은 정상·예약 장부를 유지하며 예약보다 적게 실측된 SKU만 신규 예약을 막는다.
    @Test
    void recordsCountSnapshotsAndHoldsConflictingReservations() throws Exception {
        jdbc.sql("""
                INSERT INTO location (code,name,type) VALUES
                    ('CNT-WH','실사 검증 창고','WAREHOUSE'),('CNT-OTHER','다른 실사 창고','WAREHOUSE')
                """).update();
        jdbc.sql("INSERT INTO category (code,name) VALUES ('CNT-CAT','실사 검증 분류')").update();
        jdbc.sql("""
                INSERT INTO product (name,category_id) SELECT '실사 검증 상품',id FROM category WHERE code='CNT-CAT'
                """).update();
        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price)
                SELECT p.id,v.code,'블랙','M',300,500 FROM product p
                CROSS JOIN (SELECT 'CNT-SKU-A' AS code UNION ALL SELECT 'CNT-SKU-B') v WHERE p.name='실사 검증 상품'
                """).update();
        jdbc.sql("""
                INSERT INTO inventory (product_variant_id,location_id,on_hand_quantity,defective_quantity)
                SELECT v.id,l.id,10,2 FROM product_variant v CROSS JOIN location l
                WHERE v.sku_code IN ('CNT-SKU-A','CNT-SKU-B') AND l.code='CNT-WH'
                """).update();

        try (var admin = new Browser(); var worker = new Browser(); var outsider = new Browser(); var reviewer = new Browser();
             var client = HttpClient.newHttpClient(); var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            String adminToken = loginAdmin(admin);
            String role = jdbc.sql("SELECT id FROM `role` WHERE code='INVENTORY_OPERATOR'").query(Long.class).single().toString();
            String approvalRole = jdbc.sql("SELECT id FROM `role` WHERE code='STOCK_COUNT_APPROVER'").query(Long.class).single().toString();
            String workerId = transferEmployee(admin, adminToken, worker, "count-worker", "CNT-WH", List.of(role, approvalRole));
            String reviewerId = transferEmployee(admin, adminToken, reviewer, "count-reviewer", "CNT-WH", List.of(approvalRole));
            String reviewToken = csrf(reviewer);
            transferEmployee(admin, adminToken, outsider, "count-outsider", "CNT-OTHER", List.of(role));
            String csrf = csrf(worker);
            var channel = serviceJwtTokens.issue("count-shop", List.of("reservations:read", "reservations:write"),
                    List.of("CNT-WH"), "SHOP");
            String reservationsRoute = "/api/v1/inventory-reservations";
            var previous = reservationRequest(client, "POST", reservationsRoute, channel, "cnt-reservation",
                    Map.of("reservationRequestId", "CNT-REQ-PREV", "externalTransactionId", "CNT-ORDER-PREV",
                            "locationId", "CNT-WH", "items", List.of(Map.of("skuId", "CNT-SKU-A", "quantity", 6))));
            assertThat(previous.statusCode()).isEqualTo(201);
            String activeReservation = body(previous).path("reservationId").asString();
            String route = "/api/v1/stock-counts";
            String payload = json.writeValueAsString(Map.of("countRequestId", "COUNT-R1", "locationId", "CNT-WH", "reason", "정기 실사",
                    "items", List.of(Map.of("skuId", "CNT-SKU-A", "countedQuantity", 4),
                            Map.of("skuId", "CNT-SKU-B", "countedQuantity", 7))));
            assertError(worker.send("POST", route, null, payload, "csrf"), 403, "CSRF_INVALID");
            assertError(outsider.send("POST", route, csrf(outsider), payload, "other"), 403, "FORBIDDEN");

            var first = calls.submit(() -> worker.send("POST", route, csrf, payload, "count-key1"));
            var duplicate = calls.submit(() -> worker.send("POST", route, csrf, payload, "count-key2"));
            var created = first.get();
            var replay = duplicate.get();
            assertThat(List.of(created.statusCode(), replay.statusCode())).containsExactly(201, 201);
            var result = body(created);
            String code = result.path("stockCountId").asString();
            assertThat(body(replay).path("stockCountId").asString()).isEqualTo(code);
            assertThat(result.path("status").asString()).isEqualTo("ON_HOLD");
            assertThat(result.path("requestedBy").asString()).isEqualTo(workerId);
            var firstLine = result.path("items").get(0);
            assertThat(firstLine.path("bookQuantity").asInt()).isEqualTo(10);
            assertThat(firstLine.path("reservedAtCount").asInt()).isEqualTo(6);
            assertThat(firstLine.path("hold").asBoolean()).isTrue();
            assertThat(result.path("items").get(1).path("hold").asBoolean()).isFalse();
            assertThat(saleStock("CNT-WH", "CNT-SKU-A")).containsExactly(10, 6);
            assertThat(readCatalog(worker, route + "?status=ON_HOLD").path("items").size()).isEqualTo(1);
            assertError(outsider.send("GET", route + "/" + code, null, null), 404, "NOT_FOUND");

            assertThat(body(channelGet(client, reservationsRoute + "/" + activeReservation, channel)).path("status").asString())
                    .isEqualTo("ACTIVE");
            assertError(reservationRequest(client, "POST", reservationsRoute, channel, "cnt-reservation-new",
                    Map.of("reservationRequestId", "CNT-REQ-NEW", "externalTransactionId", "CNT-ORDER-NEW",
                            "locationId", "CNT-WH", "items", List.of(Map.of("skuId", "CNT-SKU-A", "quantity", 1)))),
                    409, "RESERVATION_ON_HOLD");
            assertThat(reservationRequest(client, "POST", reservationsRoute, channel, "cnt-reservation-other",
                    Map.of("reservationRequestId", "CNT-REQ-OTHER", "externalTransactionId", "CNT-ORDER-OTHER",
                            "locationId", "CNT-WH", "items", List.of(Map.of("skuId", "CNT-SKU-B", "quantity", 1))))
                    .statusCode()).isEqualTo(201);
            assertThat(jdbc.sql("""
                    SELECT COUNT(*) FROM inventory_history WHERE reference_id=:reference AND event_type='STOCK_COUNT_HOLD'
                    """).param("reference", code).query(Long.class).single()).isEqualTo(1L);

            // 승인 전에는 기존 예약을 손대지 않고, 해제 후 최신 수량에 실사 차이만 적용한다.
            String decisionPath = route + "/" + code + "/decisions";
            String approval = json.writeValueAsString(Map.of("action", "APPROVE", "reason", "실사와 예약 재확인"));
            assertThat(readCatalog(reviewer, route + "/" + code).path("status").asString()).isEqualTo("ON_HOLD");
            assertError(worker.send("POST", decisionPath, csrf, approval, "self-count"), 403, "FORBIDDEN");
            assertError(reviewer.send("POST", decisionPath, reviewToken, approval, "count-approve"),
                    409, "RESERVATION_ON_HOLD");
            assertThat(saleStock("CNT-WH", "CNT-SKU-A")).containsExactly(10, 6);

            assertThat(reservationRequest(client, "DELETE", reservationsRoute + "/" + activeReservation,
                    channel, "cnt-release", null).statusCode()).isEqualTo(204);
            jdbc.sql("""
                    UPDATE inventory i JOIN location l ON l.id=i.location_id JOIN product_variant v ON v.id=i.product_variant_id
                    SET i.on_hand_quantity=12 WHERE l.code='CNT-WH' AND v.sku_code='CNT-SKU-B'
                    """).update();
            var approved = reviewer.send("POST", decisionPath, reviewToken, approval, "count-approve");
            assertThat(approved.statusCode()).isEqualTo(200);
            var adjusted = body(approved);
            assertThat(adjusted.path("status").asString()).isEqualTo("APPROVED");
            assertThat(adjusted.path("approvedBy").asString()).isEqualTo(reviewerId);
            assertThat(adjusted.path("items").get(0).path("hold").asBoolean()).isFalse();
            assertThat(reviewer.send("POST", decisionPath, reviewToken, approval, "count-approve-repeat").statusCode()).isEqualTo(200);
            assertThat(saleStock("CNT-WH", "CNT-SKU-A")).containsExactly(4, 0);
            assertThat(saleStock("CNT-WH", "CNT-SKU-B")).containsExactly(9, 1);
            assertThat(jdbc.sql("""
                    SELECT i.defective_quantity FROM inventory i JOIN location l ON l.id=i.location_id
                    JOIN product_variant v ON v.id=i.product_variant_id WHERE l.code='CNT-WH' AND v.sku_code='CNT-SKU-A'
                    """).query(Integer.class).single()).isEqualTo(2);
            assertThat(reservationRequest(client, "POST", reservationsRoute, channel, "cnt-after-approve",
                    Map.of("reservationRequestId", "CNT-REQ-AFTER", "externalTransactionId", "CNT-ORDER-AFTER",
                            "locationId", "CNT-WH", "items", List.of(Map.of("skuId", "CNT-SKU-A", "quantity", 1))))
                    .statusCode()).isEqualTo(201);

            // 같은 품목의 새 실사가 들어오면 이전 실사로 정상재고를 다시 바꿀 수 없다.
            var earlier = worker.send("POST", route, csrf, payload.replace("COUNT-R1", "COUNT-OLD"), "count-old");
            var newer = worker.send("POST", route, csrf, payload.replace("COUNT-R1", "COUNT-NEW"), "count-new");
            assertThat(List.of(earlier.statusCode(), newer.statusCode())).containsExactly(201, 201);
            String stalePath = route + "/" + body(earlier).path("stockCountId").asString() + "/decisions";
            assertError(reviewer.send("POST", stalePath, reviewToken, approval, "count-stale"), 409, "STATE_CONFLICT");
            String latestPath = route + "/" + body(newer).path("stockCountId").asString() + "/decisions";
            String reject = json.writeValueAsString(Map.of("action", "REJECT", "reason", "실사 기록 재검토"));
            assertThat(body(reviewer.send("POST", latestPath, reviewToken, reject, "count-reject")).path("status").asString())
                    .isEqualTo("REJECTED");
            assertThat(saleStock("CNT-WH", "CNT-SKU-A")).containsExactly(4, 1);

        }
    }


    // POS 토큰이 현재 배정된 활성 매장의 재직 정보만 읽는지 확인한다.
    @Test
    void verifiesCurrentPosEmployeeMembershipWithoutUsingAnErpLoginAccount() throws Exception {
        jdbc.sql("""
                INSERT INTO location (code,name,type) VALUES
                    ('POS-CHECK-A','POS 인증 매장 A','STORE'),('POS-CHECK-B','POS 인증 매장 B','STORE'),
                    ('POS-CHECK-WH','POS 인증 물류센터','WAREHOUSE')
                """).update();
        jdbc.sql("""
                INSERT INTO employee (code,name,employment_status,location_id)
                SELECT 'POS-CHECK-STAFF','POS 직원','ACTIVE',id FROM location WHERE code='POS-CHECK-A'
                """).update();

        var branches = List.of("POS-CHECK-A", "POS-CHECK-B", "POS-CHECK-WH");
        var pos = serviceJwtTokens.issue("pos-membership", List.of("pos-staff:read"), branches, "POS");
        var wrongScope = serviceJwtTokens.issue("pos-no-staff-read", List.of("inventory:read"), branches, "POS");
        var remoteStore = serviceJwtTokens.issue("pos-remote", List.of("pos-staff:read"), List.of("POS-CHECK-B"), "POS");
        var shop = serviceJwtTokens.issue("shop-staff-test", List.of("pos-staff:read"), branches, "SHOP");
        String route = "/api/v1/employees/POS-CHECK-STAFF/pos-access";
        String inA = route + "?locationId=POS-CHECK-A";
        String inB = route + "?locationId=POS-CHECK-B";

        try (var client = HttpClient.newHttpClient(); var staff = new Browser()) {
            loginAdmin(staff);
            assertError(staff.send("GET", inA, null, null), 401, "UNAUTHENTICATED");
            assertError(channelGet(client, inA, wrongScope), 403, "FORBIDDEN");
            assertError(channelGet(client, inA, shop), 403, "FORBIDDEN");
            assertError(channelGet(client, inA, remoteStore), 403, "FORBIDDEN");
            assertError(channelGet(client, route, pos), 400, "VALIDATION_FAILED");
            var membership = channelGet(client, inA, pos);
            assertThat(membership.statusCode()).isEqualTo(200);
            var output = body(membership);
            assertThat(output.size()).isEqualTo(3);
            assertThat(output.path("employeeCode").asString()).isEqualTo("POS-CHECK-STAFF");
            assertThat(output.path("employmentStatus").asString()).isEqualTo("ACTIVE");
            assertThat(output.path("locationId").asString()).isEqualTo("POS-CHECK-A");
            assertError(channelGet(client, inB, pos), 404, "NOT_FOUND");

            // 토큰을 그대로 사용해도 매장 이동, 퇴사, 장소 비활성화가 즉시 적용된다.
            jdbc.sql("""
                    UPDATE employee SET location_id=(SELECT id FROM location WHERE code='POS-CHECK-B')
                    WHERE code='POS-CHECK-STAFF'
                    """).update();
            assertError(channelGet(client, inA, pos), 404, "NOT_FOUND");
            assertThat(channelGet(client, inB, pos).statusCode()).isEqualTo(200);
            jdbc.sql("UPDATE employee SET employment_status='INACTIVE' WHERE code='POS-CHECK-STAFF'").update();
            assertError(channelGet(client, inB, pos), 403, "FORBIDDEN");
            jdbc.sql("UPDATE employee SET employment_status='ACTIVE' WHERE code='POS-CHECK-STAFF'").update();
            jdbc.sql("UPDATE location SET active=false WHERE code='POS-CHECK-B'").update();
            assertError(channelGet(client, inB, pos), 404, "NOT_FOUND");
            jdbc.sql("""
                    UPDATE employee SET location_id=(SELECT id FROM location WHERE code='POS-CHECK-WH')
                    WHERE code='POS-CHECK-STAFF'
                    """).update();
            assertError(channelGet(client, route + "?locationId=POS-CHECK-WH", pos), 404, "NOT_FOUND");
        }
    }


    private Map<String, ?> reserve(String request, String order, String sku, int quantity) {
        return Map.of("reservationRequestId", request, "externalTransactionId", order, "locationId", "RSV-WH",
                "items", List.of(Map.of("skuId", sku, "quantity", quantity)));
    }

    private int reserved(String sku) {
        return jdbc.sql("""
                SELECT i.reserved_quantity FROM inventory i JOIN product_variant v ON v.id=i.product_variant_id
                WHERE v.sku_code=:sku
                """).param("sku", sku).query(Integer.class).single();
    }

    private HttpResponse<String> reservationRequest(HttpClient client, String method, String path, String token,
                                                    String key, Map<String, ?> data) throws Exception {
        var request = HttpRequest.newBuilder(uri(path)).header("Authorization", "Bearer " + token);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        var body = HttpRequest.BodyPublishers.noBody();
        if (data != null) {
            request.header("Content-Type", "application/json");
            body = HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data));
        }
        return client.send(request.method(method, body).build(), HttpResponse.BodyHandlers.ofString());
    }

    // 채널 조회에서 JWT scope·장소, 판매 상태와 예약 보류의 공개 범위를 검증한다.
    @Test
    void exposesOnlyAuthorizedChannelAvailability() throws Exception {
        jdbc.sql("""
                INSERT INTO location (code,name,type) VALUES ('CH-WH','채널 물류센터','WAREHOUSE'), ('CH-STORE','채널 매장','STORE')
                """).update();
        jdbc.sql("INSERT INTO category (code,name) VALUES ('CH-CAT','채널 검증 분류')").update();
        jdbc.sql("""
                INSERT INTO product (name,category_id,active)
                SELECT names.name,c.id,names.active
                FROM category c CROSS JOIN (SELECT '채널 검증 상품' AS name,1 AS active
                    UNION ALL SELECT '채널 분리 상품',0) names WHERE c.code='CH-CAT'
                """).update();
        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price,active)
                SELECT p.id, variants.code,'블랙','M',1000,2000,variants.active
                FROM product p CROSS JOIN (
                    SELECT 'CH-SKU-A' AS code,1 AS active,'채널 검증 상품' AS name
                    UNION ALL SELECT 'CH-SKU-B',1,'채널 검증 상품'
                    UNION ALL SELECT 'CH-SKU-C',0,'채널 검증 상품'
                    UNION ALL SELECT 'CH-SKU-D',1,'채널 분리 상품'
                ) variants WHERE p.name=variants.name
                """).update();
        jdbc.sql("""
                INSERT INTO inventory (product_variant_id,location_id,on_hand_quantity,reserved_quantity,
                                       defective_quantity,safety_stock_quantity,reservation_on_hold)
                SELECT v.id,l.id,10,4,2,20,(v.sku_code='CH-SKU-A')
                FROM product_variant v CROSS JOIN location l
                WHERE v.sku_code IN ('CH-SKU-A','CH-SKU-B','CH-SKU-C','CH-SKU-D')
                      AND l.code IN ('CH-WH','CH-STORE')
                """).update();

        try (var client = HttpClient.newHttpClient(); var staff = new Browser()) {
            String route = "/api/v1/inventories";
            String token = serviceJwtTokens.issue("pos-test", List.of("inventory:read"), List.of("CH-WH"));
            String otherScope = serviceJwtTokens.issue("pos-test", List.of("reservations:read"), List.of("CH-WH"));
            var result = channelGet(client, route + "?locationId=CH-WH", token);
            assertThat(result.statusCode()).isEqualTo(200);
            var items = body(result).path("items");
            assertThat(items.size()).isEqualTo(2);
            var held = items.get(0);
            assertThat(held.path("skuId").asString()).isEqualTo("CH-SKU-A");
            assertThat(held.path("availableQuantity").asInt()).isEqualTo(6);
            assertThat(held.path("reservationAvailable").asBoolean()).isFalse();
            assertThat(held.has("defectiveQuantity")).isFalse();
            assertThat(held.has("safetyStockQuantity")).isFalse();
            assertThat(items.get(1).path("reservationAvailable").asBoolean()).isTrue();
            assertThat(body(channelGet(client, route + "?locationId=CH-WH&size=1", token)).path("hasNext").asBoolean())
                    .isTrue();
            assertThat(body(channelGet(client, route + "?locationId=CH-WH&skuId=CH-SKU-B", token)).path("items").size())
                    .isEqualTo(1);
            assertError(channelGet(client, route, token), 400, "VALIDATION_FAILED");
            assertError(channelGet(client, route + "?locationId=CH-STORE", token), 403, "FORBIDDEN");
            assertError(channelGet(client, route + "?locationId=CH-WH", otherScope), 403, "FORBIDDEN");
            assertError(channelGet(client, route + "?locationId=CH-WH", "bad-token"), 401, "UNAUTHENTICATED");
            loginAdmin(staff);
            assertError(staff.send("GET", route + "?locationId=CH-WH", null, null), 401, "UNAUTHENTICATED");
        }
    }

    // 채널 목록의 페이지·바코드·활성 상태와 상세 응답의 공개 필드를 확인한다.
    @Test
    void exposesOnlyActiveProductsAndPublicSkuFieldsToSalesChannels() throws Exception {
        jdbc.sql("INSERT INTO category (code,name) VALUES ('CHANNEL-PRODUCTS','채널 상품 검증 분류')").update();
        long category = jdbc.sql("SELECT id FROM category WHERE code = 'CHANNEL-PRODUCTS'").query(Long.class).single();
        jdbc.sql("""
                INSERT INTO product (name,category_id,active) VALUES
                    ('VT 상품 A',:category,TRUE), ('VT 상품 B',:category,TRUE),
                    ('VT 상품 C',:category,FALSE), ('VT 상품 D',:category,TRUE)
                """).param("category", category).update();
        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,barcode,color,size,purchase_cost,base_price,active)
                SELECT p.id,v.code,v.barcode,'네이비','M',1100,22000,v.active
                FROM product p JOIN (
                    SELECT 'VT 상품 A' AS name,'VT-NM' AS code,'00700001' AS barcode,TRUE AS active
                    UNION ALL SELECT 'VT 상품 A','VT-NL','00700002',TRUE
                    UNION ALL SELECT 'VT 상품 A','VT-OLD','00700003',FALSE
                    UNION ALL SELECT 'VT 상품 B','VT-BM','00700004',TRUE
                    UNION ALL SELECT 'VT 상품 C','VT-CM','00700005',TRUE
                    UNION ALL SELECT 'VT 상품 D','VT-DM','00700006',FALSE
                ) v ON v.name = p.name WHERE p.category_id = :category
                """).param("category", category).update();
        String route = "/api/v1/products";
        String categoryQuery = route + "?categoryId=" + category;
        var pos = serviceJwtTokens.issue("pos-catalog", List.of("catalog:read"), List.of("HQ"), "POS");
        var shop = serviceJwtTokens.issue("shop-catalog", List.of("catalog:read"), List.of("HQ"), "SHOP");
        var noScope = serviceJwtTokens.issue("pos-stock-only", List.of("inventory:read"), List.of("HQ"), "POS");
        var noChannel = serviceJwtTokens.issue("catalog-no-channel", List.of("catalog:read"), List.of("HQ"));
        try (var http = HttpClient.newHttpClient(); var staff = new Browser()) {
            var first = channelGet(http, categoryQuery + "&size=1", pos);
            assertThat(first.statusCode()).isEqualTo(200);
            assertThat(body(first).path("hasNext").asBoolean()).isTrue();
            var product = body(first).path("items").get(0);
            assertThat(product.path("name").asString()).isEqualTo("VT 상품 A");
            assertThat(product.path("skus").size()).isEqualTo(2);
            var sku = product.path("skus").get(0);
            assertThat(sku.path("skuId").asString()).isEqualTo("VT-NM");
            assertThat(sku.path("basePrice").asString()).isEqualTo("22000");
            assertThat(sku.has("purchaseCost")).isFalse();
            assertThat(sku.has("active")).isFalse();
            assertThat(product.has("active")).isFalse();
            assertThat(product.path("seasonId").isNull()).isTrue();
            var second = body(channelGet(http, categoryQuery + "&size=1&page=1", shop));
            assertThat(second.path("items").get(0).path("name").asString()).isEqualTo("VT 상품 B");
            assertThat(second.path("hasNext").asBoolean()).isFalse();
            assertThat(body(channelGet(http, categoryQuery + "&q=VT-N", pos)).path("items").size()).isEqualTo(1);
            assertThat(body(channelGet(http, route + "?barcode=00700001", shop)).path("items").get(0)).isEqualTo(product);
            for (String query : List.of("barcode=700001", "barcode=00700003", "q=VT-OLD", "q=%25")) {
                assertThat(body(channelGet(http, route + "?" + query, pos)).path("items").size()).isZero();
            }

            String detail = route + "/" + product.path("productId").asString();
            assertThat(body(channelGet(http, detail, shop))).isEqualTo(product);
            for (String name : List.of("VT 상품 C", "VT 상품 D")) {
                long unavailable = jdbc.sql("SELECT id FROM product WHERE category_id=:category AND name=:name")
                        .param("category", category).param("name", name).query(Long.class).single();
                assertError(channelGet(http, route + "/" + unavailable, pos), 404, "NOT_FOUND");
            }
            assertError(channelGet(http, route + "?size=101", shop), 400, "VALIDATION_FAILED");
            assertError(channelGet(http, detail, noScope), 403, "FORBIDDEN");
            assertError(channelGet(http, detail, noChannel), 403, "FORBIDDEN");
            assertError(channelGet(http, detail, "invalid-token"), 401, "UNAUTHENTICATED");
            loginAdmin(staff);
            assertError(staff.send("GET", detail, null, null), 401, "UNAUTHENTICATED");
        }
    }

    // 반품 접수는 채널·장소와 정확한 7일 기한을 확인하며 재고를 변경하지 않는다.
    @Test
    void limitsReturnIntakeToOriginalChannelStoreAndSevenDays() throws Exception {
        seedReturnSales();
        String path = "/api/v1/returns";
        var scope = List.of("returns:read", "returns:write");
        var pos = serviceJwtTokens.issue("pos-return", scope, List.of("RET-STORE"), "POS");
        var other = serviceJwtTokens.issue("pos-return-other", scope, List.of("HQ"), "POS");
        var shop = serviceJwtTokens.issue("shop-return", scope, List.of("RET-WH"), "SHOP");
        var readOnly = serviceJwtTokens.issue("pos-return-reader", List.of("returns:read"), List.of("RET-STORE"), "POS");
        try (var http = HttpClient.newHttpClient(); var staff = new Browser()) {
            var original = returnInput("RET-ORDER-P", "RET-P-A", "2025-01-08T00:00:00Z", 1);
            assertError(reservationRequest(http, "POST", path, other, "wrong-store-ret", original), 403, "FORBIDDEN");
            assertError(reservationRequest(http, "POST", path, readOnly, "read-only-ret", original), 403, "FORBIDDEN");
            assertError(reservationRequest(http, "POST", path, pos, "too-late-ret",
                    returnInput("RET-ORDER-P", "RET-P-LATE", "2025-01-08T00:00:00.000001Z", 1)),
                    409, "RETURN_WINDOW_EXPIRED");
            assertError(reservationRequest(http, "POST", path, shop, "shop-unshipped",
                    returnInput("RET-ORDER-OPEN", "RET-S-OPEN", "2025-01-03T00:00:00Z", 1)),
                    409, "STATE_CONFLICT");

            var first = reservationRequest(http, "POST", path, pos, "return-pos-a", original);
            assertThat(first.statusCode()).isEqualTo(201);
            var result = body(first);
            assertThat(result.path("status").asString()).isEqualTo("REQUESTED");
            assertThat(result.path("locationId").asString()).isEqualTo("RET-STORE");
            var returnId = result.path("returnId").asString();
            assertThat(body(channelGet(http, path + "/" + returnId, pos))).isEqualTo(result);
            assertThat(body(channelGet(http, path + "?externalReturnId=RET-P-A", readOnly)).path("items").get(0))
                    .isEqualTo(result);
            assertError(channelGet(http, path + "/" + returnId, other), 404, "NOT_FOUND");
            assertError(channelGet(http, path + "/" + returnId, shop), 404, "NOT_FOUND");
            loginAdmin(staff);
            assertError(staff.send("GET", path + "/" + returnId, null, null), 401, "UNAUTHENTICATED");
            var shopReturn = reservationRequest(http, "POST", path, shop, "shop-return-ready",
                    returnInput("RET-ORDER-S", "RET-S-A", "2025-01-10T00:00:00Z", 1));
            assertThat(shopReturn.statusCode()).isEqualTo(201);
            assertThat(body(shopReturn).path("locationId").asString()).isEqualTo("RET-WH");
            assertThat(saleStock("RET-STORE", "RET-SKU")).containsExactly(9, 0);
            assertThat(saleStock("RET-WH", "RET-SKU")).containsExactly(9, 0);
        }
    }

    // 서로 다른 반품 ID의 동시 접수에도 원판매 수량을 넘지 않고 유실 응답은 기존 반품을 복구한다.
    @Test
    void serializesReturnQuantitiesAndPreservesBusinessIdempotency() throws Exception {
        seedReturnSales();
        String path = "/api/v1/returns";
        var pos = serviceJwtTokens.issue("pos-return-limits", List.of("returns:read", "returns:write"),
                List.of("RET-STORE"), "POS");
        try (var http = HttpClient.newHttpClient(); var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = returnInput("RET-ORDER-P", "RET-P-FIRST", "2025-01-02T00:00:00Z", 1);
            var accepted = reservationRequest(http, "POST", path, pos, "same-return", first);
            assertThat(accepted.statusCode()).isEqualTo(201);
            assertThat(body(reservationRequest(http, "POST", path, pos, "same-return", first))).isEqualTo(body(accepted));
            jdbc.sql("DELETE FROM idempotency_record WHERE operation='RETURN_CREATE' AND idempotency_key='same-return'").update();
            assertThat(body(reservationRequest(http, "POST", path, pos, "new-key", first))).isEqualTo(body(accepted));
            assertError(reservationRequest(http, "POST", path, pos, "different-key-conflict",
                    returnInput("RET-ORDER-P", "RET-P-FIRST", "2025-01-02T00:00:00Z", 2)), 409, "IDEMPOTENCY_CONFLICT");
            var a = pool.submit(() -> reservationRequest(http, "POST", path, pos, "concurrent-a",
                    returnInput("RET-ORDER-P", "RET-P-B", "2025-01-02T00:00:00Z", 2)));
            var b = pool.submit(() -> reservationRequest(http, "POST", path, pos, "concurrent-b",
                    returnInput("RET-ORDER-P", "RET-P-C", "2025-01-02T00:00:00Z", 2)));
            var x = a.get();
            var y = b.get();
            assertThat(List.of(x.statusCode(), y.statusCode())).containsExactlyInAnyOrder(201, 409);
            assertError(x.statusCode() == 409 ? x : y, 409, "QUANTITY_LIMIT_EXCEEDED");
            assertThat(jdbc.sql("""
                    SELECT SUM(i.requested_quantity) FROM sales_return_item i JOIN sales_item s ON s.id=i.sales_item_id
                    JOIN sales sale ON sale.id=s.sales_id WHERE sale.external_transaction_id='RET-ORDER-P'
                    """).query(Integer.class).single()).isEqualTo(3);
        }
    }

    // ERP 검수는 담당 장소의 정상·불량 수량과 직원 이력을 한 번만 확정한다.
    @Test
    void inspectsReturnsOnceWithSeparateNormalAndDefectiveStock() throws Exception {
        seedReturnSales();
        var pos = serviceJwtTokens.issue("inspection-channel", List.of("returns:read", "returns:write"),
                List.of("RET-STORE"), "POS");
        String channel = "/api/v1/returns";
        String adminPath = "/api/v1/admin/returns";
        var role = jdbc.sql("SELECT CAST(id AS CHAR) FROM `role` WHERE code='INVENTORY_OPERATOR'").query(String.class).single();
        try (var http = HttpClient.newHttpClient(); var admin = new Browser(); var staff = new Browser();
             var outsider = new Browser(); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            String adminCsrf = loginAdmin(admin);
            var employeeId = transferEmployee(admin, adminCsrf, staff, "ret-inspector", "RET-STORE", List.of(role));
            transferEmployee(admin, adminCsrf, outsider, "ret-other-inspector", "RET-WH", List.of(role));
            var created = reservationRequest(http, "POST", channel, pos, "return-inspection-request",
                    returnInput("RET-ORDER-P", "RET-INSPECT", "2025-01-02T00:00:00Z", 3));
            assertThat(created.statusCode()).isEqualTo(201);
            String id = body(created).path("returnId").asString();
            String action = adminPath + "/" + id + "/inspections";
            String csrf = csrf(staff);
            var result = """
                    {"items":[{"externalItemId":"ITEM-RET","normalQuantity":1,"defectiveQuantity":1}],"note":"스냅샷 검수"}
                    """;
            assertError(staff.send("POST", action, null, result, "inspect-csrf"), 403, "CSRF_INVALID");
            assertError(admin.send("POST", action, adminCsrf, result, "inspect-admin"), 403, "FORBIDDEN");
            assertError(outsider.send("POST", action, csrf(outsider), result, "inspect-other"), 404, "NOT_FOUND");
            assertError(outsider.send("GET", adminPath + "?locationId=RET-STORE", null, null), 403, "FORBIDDEN");
            assertError(staff.send("POST", action, csrf, result.replace("\"normalQuantity\":1", "\"normalQuantity\":3"),
                    "inspect-exceeds"), 409, "QUANTITY_LIMIT_EXCEEDED");

            var first = workers.submit(() -> staff.send("POST", action, csrf, result, "inspect-first"));
            var second = workers.submit(() -> staff.send("POST", action, csrf, result, "inspect-second"));
            var a = first.get();
            var b = second.get();
            assertThat(List.of(a.statusCode(), b.statusCode())).containsExactly(200, 200);
            assertThat(body(a)).isEqualTo(body(b));
            assertThat(body(a).path("status").asString()).isEqualTo("INSPECTED");
            assertThat(body(a).path("items").get(0).path("defectiveQuantity").asInt()).isEqualTo(1);
            assertError(staff.send("POST", action, csrf, result.replace("\"normalQuantity\":1", "\"normalQuantity\":2"),
                    "inspect-changed"), 409, "IDEMPOTENCY_CONFLICT");

            assertThat(saleStock("RET-STORE", "RET-SKU")).containsExactly(10, 0);
            assertThat(saleStock("RET-WH", "RET-SKU")).containsExactly(9, 0);
            assertThat(jdbc.sql("""
                    SELECT defective_after-defective_before FROM inventory_history WHERE event_type='RETURN_INSPECT'
                    AND reference_id=:id AND actor_employee_id=:worker
                    """).param("id", id).param("worker", Long.parseLong(employeeId)).query(Integer.class).list()).containsExactly(1);
            assertThat(jdbc.sql("""
                    SELECT COUNT(*) FROM audit_log WHERE operation='RETURN_INSPECT' AND target_identifier=:id
                    """).param("id", id).query(Long.class).single()).isEqualTo(1L);
            assertThat(body(staff.send("GET", adminPath + "?status=INSPECTED&sourceSystem=POS", null, null))
                    .path("items").get(0)).isEqualTo(body(a));
            assertThat(body(channelGet(http, channel + "/" + id, pos))).isEqualTo(body(a));

            var remainder = reservationRequest(http, "POST", channel, pos, "remaining-after-inspect",
                    returnInput("RET-ORDER-P", "RET-INSPECT-REMAINDER", "2025-01-03T00:00:00Z", 1));
            assertThat(remainder.statusCode()).isEqualTo(201);
        }
    }

    // 검수된 품목의 완료 환불만 기록하고 다른 반품까지 합산하여 원판매 실결제액을 보호한다.
    @Test
    void confirmsChannelRefundsOnceWithoutChangingInspectedInventory() throws Exception {
        seedReturnSales();
        var pos = serviceJwtTokens.issue("pos-refund", List.of("returns:read", "returns:write"), List.of("RET-STORE"), "POS");
        var outsider = serviceJwtTokens.issue("pos-refund-other", List.of("returns:read", "returns:write"), List.of("HQ"), "POS");
        var shop = serviceJwtTokens.issue("shop-refund", List.of("returns:read", "returns:write"), List.of("RET-STORE"), "SHOP");
        String api = "/api/v1/returns";
        var role = jdbc.sql("SELECT CAST(id AS CHAR) FROM `role` WHERE code='INVENTORY_OPERATOR'").query(String.class).single();
        try (var http = HttpClient.newHttpClient(); var admin = new Browser(); var staff = new Browser();
             var concurrent = Executors.newVirtualThreadPerTaskExecutor()) {
            transferEmployee(admin, loginAdmin(admin), staff, "ret-refund-inspector", "RET-STORE", List.of(role));
            var csrf = csrf(staff);
            var first = reservationRequest(http, "POST", api, pos, "refund-request-one",
                    returnInput("RET-ORDER-P", "RET-REFUND-ONE", "2025-01-02T00:00:00Z", 1));
            var second = reservationRequest(http, "POST", api, pos, "refund-request-two",
                    returnInput("RET-ORDER-P", "RET-REFUND-TWO", "2025-01-02T00:00:00Z", 2));
            assertThat(List.of(first.statusCode(),second.statusCode())).containsExactly(201, 201);
            String firstId = body(first).path("returnId").asString();
            String secondId = body(second).path("returnId").asString();
            String firstRoute = api + "/" + firstId + "/refund-confirmations";
            String secondRoute = api + "/" + secondId + "/refund-confirmations";
            assertError(reservationRequest(http, "POST", firstRoute, pos, "refund-too-early",
                    refundInput("REF-FIRST", Instant.now().toString(), "2000")), 409, "STATE_CONFLICT");

            String timeFirst = inspectedAt(staff, csrf, firstId, "refund-inspection-first", 1);
            String timeSecond = inspectedAt(staff, csrf, secondId, "refund-inspection-second", 2);
            var stock = saleStock("RET-STORE", "RET-SKU");
            var input = refundInput("REF-FIRST", timeFirst, "2000");
            assertError(reservationRequest(http, "POST", firstRoute, outsider, "refund-other-place", input), 404, "NOT_FOUND");
            assertError(reservationRequest(http, "POST", firstRoute, shop, "refund-other-channel", input), 404, "NOT_FOUND");
            var a = concurrent.submit(() -> reservationRequest(http, "POST", firstRoute, pos, "refund-first", input));
            var b = concurrent.submit(() -> reservationRequest(http, "POST", firstRoute, pos, "refund-first-repeat", input));
            var x = a.get();
            var y = b.get();
            assertThat(List.of(x.statusCode(), y.statusCode())).containsExactly(201, 201);
            assertThat(body(x)).isEqualTo(body(y));
            assertThat(body(channelGet(http, firstRoute + "?externalRefundId=REF-FIRST", pos)).path("items").get(0))
                    .isEqualTo(body(x));
            assertThat(body(channelGet(http, api + "/" + firstId, pos)).path("status").asString()).isEqualTo("REFUNDED");
            assertError(reservationRequest(http, "POST", firstRoute, pos, "refund-same-key-change",
                    refundInput("REF-FIRST", timeFirst, "1000")), 409, "IDEMPOTENCY_CONFLICT");
            assertError(reservationRequest(http, "POST", secondRoute, pos, "refund-beyond-cumulative",
                    refundInput("REF-SECOND", timeSecond, "4001")), 409, "REFUND_LIMIT_EXCEEDED");
            var completed = reservationRequest(http, "POST", secondRoute, pos, "refund-second",
                    refundInput("REF-SECOND", timeSecond, "4000"));
            assertThat(completed.statusCode()).isEqualTo(201);
            assertThat(saleStock("RET-STORE", "RET-SKU")).isEqualTo(stock);
            assertThat(jdbc.sql("""
                    SELECT SUM(i.amount) FROM sales_return_refund_item i JOIN sales_return_refund f ON f.id=i.refund_id
                    WHERE f.external_refund_id IN ('REF-FIRST', 'REF-SECOND')
                    """).query(Integer.class).single()).isEqualTo(6000);
            assertChannelAudit("pos-refund", "REFUND_CONFIRM", "REFUND", body(x).path("refundId").asString(), List.of(x, y));
            assertChannelAudit("pos-refund", "REFUND_CONFIRM", "REFUND", body(completed).path("refundId").asString(), List.of(completed));
            assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE operation=\'REFUND_CONFIRM\'").query(Long.class).single())
                    .isEqualTo(2);
        }
    }

    // 동일 업무의 성공 응답 중 최초 반영을 담당한 요청의 추적 ID만 남아야 한다.
    private void assertChannelAudit(String client, String operation, String type, String target,
                                    List<HttpResponse<String>> successes) {
        var traces = successes.stream().map(response -> response.headers().firstValue("X-Trace-Id").orElseThrow()).toList();
        String auditTrace = jdbc.sql("""
                SELECT trace_id FROM audit_log WHERE actor_type=\'SERVICE_CLIENT\' AND actor_identifier=:client
                AND operation=:operation AND target_type=:type AND target_identifier=:target AND result=\'SUCCESS\'
                AND reason IS NULL
                """).param("client", client).param("operation", operation).param("type", type).param("target", target)
                .query(String.class).single();
        assertThat(auditTrace).isIn(traces);
    }

    private String inspectedAt(Browser staff, String csrf, String id, String key, int quantity) throws Exception {
        var result = staff.send("POST", "/api/v1/admin/returns/" + id + "/inspections", csrf, """
                {"items":[{"externalItemId":"ITEM-RET","normalQuantity":%d,"defectiveQuantity":0}]}
                """.formatted(quantity), key);
        assertThat(result.statusCode()).isEqualTo(200);
        return body(result).path("inspectedAt").asString();
    }

    private Map<String, ?> refundInput(String reference, String time, String amount) {
        return Map.of("externalRefundId", reference, "completedAt", time,
                "items", List.of(Map.of("externalItemId", "ITEM-RET", "amount", amount)));
    }

    private Map<String, ?> returnInput(String sale, String reference, String date, int quantity) {
        return Map.of("externalReturnId", reference, "externalTransactionId", sale, "requestedAt", date,
                "items", List.of(Map.of("externalItemId", "item-ret", "quantity", quantity)));
    }

    private void seedReturnSales() {
        // 반품 테스트마다 같은 원거래를 재사용하되 이전 테스트의 반품 신청은 격리 테스트 DB에서 제거한다.
        jdbc.sql("""
                DELETE i FROM sales_return_refund_item i JOIN sales_return_refund f ON f.id=i.refund_id
                JOIN sales_return r ON r.id=f.sales_return_id WHERE r.external_return_id LIKE 'RET-%'
                """).update();
        jdbc.sql("""
                DELETE f FROM sales_return_refund f JOIN sales_return r ON r.id=f.sales_return_id
                WHERE r.external_return_id LIKE 'RET-%'
                """).update();
        jdbc.sql("""
                DELETE i FROM sales_return_item i JOIN sales_return r ON r.id=i.sales_return_id
                WHERE r.external_return_id LIKE 'RET-%'
                """).update();
        jdbc.sql("DELETE FROM sales_return WHERE external_return_id LIKE 'RET-%'").update();
        jdbc.sql("""
                UPDATE inventory i JOIN product_variant v ON v.id=i.product_variant_id
                SET i.on_hand_quantity=9, i.defective_quantity=0 WHERE v.sku_code='RET-SKU'
                """).update();
        if (jdbc.sql("SELECT EXISTS(SELECT 1 FROM sales WHERE external_transaction_id='RET-ORDER-P')")
                .query(Boolean.class).single()) {
            return;
        }
        jdbc.sql("""
                INSERT INTO location (code,name,type) VALUES ('RET-STORE','반품 매장','STORE'), ('RET-WH','반품 센터','WAREHOUSE')
                """).update();
        jdbc.sql("INSERT INTO category (code,name) VALUES ('RET-CAT','반품 상품군')").update();
        jdbc.sql("INSERT INTO product (name,category_id) SELECT '반품 검증 상품',id FROM category WHERE code='RET-CAT'").update();
        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price)
                SELECT id,'RET-SKU','네이비','M',1000,2000 FROM product WHERE name='반품 검증 상품'
                """).update();
        jdbc.sql("""
                INSERT INTO inventory (product_variant_id,location_id,on_hand_quantity)
                SELECT v.id,l.id,9 FROM product_variant v CROSS JOIN location l
                WHERE v.sku_code='RET-SKU' AND l.code IN ('RET-STORE','RET-WH')
                """).update();
        jdbc.sql("""
                INSERT INTO inventory_reservation (reservation_code,source_system,external_transaction_id,location_id,status,created_at)
                SELECT CONCAT('RSV-',data.external_id),data.source,data.external_id,l.id,data.status,'2025-01-01 00:00:00'
                FROM location l JOIN (
                    SELECT 'RET-ORDER-P' external_id,'POS' source,'RET-STORE' code,'CONSUMED' status
                    UNION ALL SELECT 'RET-ORDER-S','SHOP','RET-WH','CONSUMED'
                    UNION ALL SELECT 'RET-ORDER-OPEN','SHOP','RET-WH','CONFIRMED'
                ) data ON data.code=l.code
                """).update();
        jdbc.sql("""
                INSERT INTO sales (sale_code,source_system,external_transaction_id,location_id,reservation_id,confirmed_at,shipped_at)
                SELECT CONCAT('SAL-',external_transaction_id),source_system,external_transaction_id,location_id,id,
                    '2025-01-01 00:00:00',IF(external_transaction_id='RET-ORDER-S','2025-01-03 00:00:00',NULL)
                FROM inventory_reservation WHERE external_transaction_id IN ('RET-ORDER-P','RET-ORDER-S','RET-ORDER-OPEN')
                """).update();
        jdbc.sql("""
                INSERT INTO sales_item (sales_id,product_variant_id,external_item_id,sku_code,product_name,quantity,
                    unit_price,discount_amount,paid_amount)
                SELECT s.id,v.id,'ITEM-RET','RET-SKU','반품 검증 상품',3,2000,0,6000
                FROM sales s CROSS JOIN product_variant v WHERE s.external_transaction_id LIKE 'RET-ORDER-%'
                AND v.sku_code='RET-SKU'
                """).update();
    }

    // 서울 자정 양쪽 판매에 중복 조인 없이 매출을 집계하고 별도 영업일에 완료 환불을 차감한다.
    @Test
    void aggregatesSeoulBusinessDatesByChannelSkuLocationAndCurrentCategory() throws Exception {
        seedStatistics();
        var category = jdbc.sql("SELECT id FROM category WHERE code='STAT-CAT'").query(Long.class).single();
        String path = "/api/v1/statistics/sales";
        String dates = "?from=2025-02-01&to=2025-02-03";
        try (var admin = new Browser(); var worker = new Browser()) {
            String token = loginAdmin(admin);
            transferEmployee(admin, token, worker, "stat-worker", "STAT-STORE",
                    List.of(jdbc.sql("SELECT CAST(id AS CHAR) FROM `role` WHERE code='INVENTORY_OPERATOR'")
                            .query(String.class).single()));
            assertError(worker.send("GET", path + dates, null, null), 403, "FORBIDDEN");
            assertError(admin.send("GET", path + "?from=2025-02-03&to=2025-02-01", null, null), 400, "VALIDATION_FAILED");
            assertError(admin.send("GET", path + dates + "&bucketBy=UNKNOWN", null, null), 400, "VALIDATION_FAILED");

            var result = admin.send("GET", path + dates, null, null);
            assertThat(result.statusCode()).isEqualTo(200);
            assertThat(body(result).path("timeZone").asString()).isEqualTo("Asia/Seoul");
            var days = body(result).path("items");
            assertThat(days.size()).isEqualTo(3);
            assertThat(days.get(0).path("date").asString()).isEqualTo("2025-02-01");
            assertThat(days.get(0).path("grossAmount").asString()).isEqualTo("3000");
            assertThat(days.get(0).path("discountAmount").asString()).isEqualTo("300");
            assertThat(days.get(0).path("soldQuantity").asInt()).isEqualTo(3);
            assertThat(days.get(0).path("netAmount").asString()).isEqualTo("2700");
            assertThat(days.get(1).path("netAmount").asString()).isEqualTo("4000");
            assertThat(days.get(1).path("date").asString()).isEqualTo("2025-02-02");
            assertThat(days.get(2).path("refundAmount").asString()).isEqualTo("900");
            assertThat(days.get(2).path("soldQuantity").asInt()).isZero();
            assertThat(days.get(2).path("netAmount").asString()).isEqualTo("-900");

            var categories = body(admin.send("GET", path + dates + "&categoryId=" + category + "&bucketBy=CATEGORY",
                    null, null)).path("items");
            assertThat(categories.get(0).path("categoryId").asString()).isEqualTo(category.toString());
            var channels = body(admin.send("GET", path + dates + "&sourceSystem=SHOP&bucketBy=CHANNEL", null, null))
                    .path("items");
            assertThat(channels.size()).isEqualTo(1);
            assertThat(channels.get(0).path("sourceSystem").asString()).isEqualTo("SHOP");
            var stores = body(admin.send("GET", path + dates + "&locationId=STAT-STORE&bucketBy=LOCATION",
                    null, null)).path("items");
            assertThat(stores.size()).isEqualTo(2);
            assertThat(stores.get(1).path("locationId").asString()).isEqualTo("STAT-STORE");
            var skus = body(admin.send("GET", path + "?from=2025-02-02&to=2025-02-02&skuId=STAT-SKU&bucketBy=SKU",
                    null, null)).path("items");
            assertThat(skus.size()).isEqualTo(1);
            assertThat(skus.get(0).path("skuId").asString()).isEqualTo("STAT-SKU");
        }
    }

    private void seedStatistics() {
        jdbc.sql("""
                INSERT INTO location (code,name,type) VALUES ('STAT-STORE','집계 매장','STORE'), ('STAT-WH','집계 창고','WAREHOUSE')
                """).update();
        jdbc.sql("INSERT INTO category (code,name) VALUES ('STAT-CAT','매출 통계 분류')").update();
        jdbc.sql("INSERT INTO product (name,category_id) SELECT '집계 검증 상품',id FROM category WHERE code='STAT-CAT'").update();
        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price)
                SELECT id,'STAT-SKU','네이비','M',500,1000 FROM product WHERE name='집계 검증 상품'
                """).update();
        jdbc.sql("""
                INSERT INTO inventory_reservation (reservation_code,source_system,external_transaction_id,location_id,status,created_at)
                SELECT CONCAT('RSV-',d.tx),d.source,d.tx,l.id,d.status,'2025-02-01 13:00:00'
                FROM location l JOIN (
                    SELECT 'STAT-POS' tx,'POS' source,'STAT-STORE' place,'CONSUMED' status
                    UNION ALL SELECT 'STAT-SHOP','SHOP','STAT-WH','CONSUMED'
                    UNION ALL SELECT 'STAT-CANCELLED','SHOP','STAT-WH','RELEASED'
                ) d ON d.place=l.code
                """).update();
        jdbc.sql("""
                INSERT INTO sales (sale_code,source_system,external_transaction_id,location_id,reservation_id,confirmed_at,
                    recognized_at,shipped_at)
                SELECT CONCAT('SAL-',external_transaction_id),source_system,external_transaction_id,location_id,id,'2025-02-01 14:00:00',
                    CASE external_transaction_id WHEN 'STAT-POS' THEN '2025-02-01 14:59:59.999999'
                        WHEN 'STAT-SHOP' THEN '2025-02-01 15:00:00' END,
                    IF(external_transaction_id='STAT-SHOP','2025-02-01 15:00:00',NULL)
                FROM inventory_reservation WHERE external_transaction_id IN ('STAT-POS','STAT-SHOP','STAT-CANCELLED')
                """).update();
        jdbc.sql("""
                INSERT INTO sales_item (sales_id,product_variant_id,external_item_id,sku_code,product_name,quantity,
                    unit_price,discount_amount,paid_amount)
                SELECT s.id,v.id,'STAT-ITEM','STAT-SKU','집계 검증 상품',IF(s.source_system='POS',3,4),
                    1000,IF(s.source_system='POS',300,0),IF(s.source_system='POS',2700,4000)
                FROM sales s CROSS JOIN product_variant v WHERE s.external_transaction_id LIKE 'STAT-%' AND v.sku_code='STAT-SKU'
                """).update();
        jdbc.sql("""
                INSERT INTO sales_return (sales_id,location_id,source_system,external_return_id,status,requested_at,inspected_at)
                SELECT s.id,s.location_id,'POS','STAT-RETURN','REFUNDED','2025-02-02 01:00:00','2025-02-02 04:00:00'
                FROM sales s WHERE s.external_transaction_id='STAT-POS'
                """).update();
        jdbc.sql("""
                INSERT INTO sales_return_item (sales_return_id,sales_item_id,requested_quantity,normal_quantity)
                SELECT r.id,i.id,1,1 FROM sales_return r JOIN sales_item i ON i.sales_id=r.sales_id
                WHERE r.external_return_id='STAT-RETURN'
                """).update();
        jdbc.sql("""
                INSERT INTO sales_return_refund (sales_return_id,source_system,external_refund_id,completed_at)
                SELECT id,'POS','STAT-REFUND','2025-02-02 15:00:00' FROM sales_return WHERE external_return_id='STAT-RETURN'
                """).update();
        jdbc.sql("""
                INSERT INTO sales_return_refund_item (refund_id,sales_return_item_id,amount)
                SELECT f.id,i.id,900 FROM sales_return_refund f JOIN sales_return_item i ON i.sales_return_id=f.sales_return_id
                WHERE f.external_refund_id='STAT-REFUND'
                """).update();
    }

    // 이동 중 수량을 도착지에서만 세고 원장마다 다른 업무 상태를 장소별로 분리한다.
    @Test
    void aggregatesDashboardStockAndPendingWorkByAuthorizedLocation() throws Exception {
        jdbc.sql("""
                INSERT INTO location (code,name,type) VALUES
                    ('DASH-FROM','대시보드 출발 매장','STORE'),('DASH-TO','대시보드 도착 매장','STORE')
                """).update();
        jdbc.sql("INSERT INTO category (code,name) VALUES ('DASH-CAT','대시보드 분류')").update();
        jdbc.sql("INSERT INTO product (name,category_id) SELECT '대시보드 상품',id FROM category WHERE code='DASH-CAT'").update();
        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price)
                SELECT id,'DASH-SKU','네이비','M',500,1000 FROM product WHERE name='대시보드 상품'
                """).update();
        jdbc.sql("""
                INSERT INTO inventory (product_variant_id,location_id,on_hand_quantity,reserved_quantity,defective_quantity,safety_stock_quantity)
                SELECT v.id,l.id,IF(l.code='DASH-FROM',10,25),IF(l.code='DASH-FROM',4,0),2,8
                FROM product_variant v CROSS JOIN location l WHERE v.sku_code='DASH-SKU' AND l.code IN ('DASH-FROM','DASH-TO')
                """).update();
        jdbc.sql("""
                INSERT INTO stock_transfer (transfer_number,source_location_id,destination_location_id,status,requested_at,requested_by_employee_id)
                SELECT CONCAT('DASH-',kind.status),f.id,t.id,kind.status,UTC_TIMESTAMP(6),101
                FROM location f CROSS JOIN location t CROSS JOIN (SELECT 'EXCEPTION' status UNION ALL SELECT 'REQUESTED') kind
                WHERE f.code='DASH-FROM' AND t.code='DASH-TO'
                """).update();
        jdbc.sql("""
                INSERT INTO stock_transfer_item (stock_transfer_id,product_variant_id,requested_quantity,shipped_quantity,
                    received_quantity,approved_loss_quantity)
                SELECT t.id,v.id,8,8,3,1 FROM stock_transfer t CROSS JOIN product_variant v
                WHERE t.transfer_number='DASH-EXCEPTION' AND v.sku_code='DASH-SKU'
                """).update();
        jdbc.sql("""
                INSERT INTO stock_count (location_id,status,recorded_at,requested_by_employee_id)
                SELECT id,'ON_HOLD',UTC_TIMESTAMP(6),101 FROM location WHERE code='DASH-TO'
                """).update();
        jdbc.sql("""
                INSERT INTO integration_client (client_id,secret_hash,source_system) VALUES ('dash-pos','fixture','POS')
                """).update();
        jdbc.sql("""
                INSERT INTO inventory_reservation (reservation_code,source_system,external_transaction_id,location_id,status,created_at)
                SELECT 'DASH-RSV','POS','DASH-TX',id,'ACTIVE',UTC_TIMESTAMP(6) FROM location WHERE code='DASH-FROM'
                """).update();
        jdbc.sql("""
                INSERT INTO integration_log (integration_client_id,operation,transaction_id,trace_id,result,occurred_at)
                SELECT c.id, a.operation,'DASH-TX',a.operation,a.result,UTC_TIMESTAMP(6) + INTERVAL a.sec SECOND
                FROM integration_client c CROSS JOIN (
                    SELECT 'SALE_CONFIRM' operation,'REQUIRES_REVIEW' result,0 sec
                    UNION ALL SELECT 'RETURN_CREATE','RETRY_PENDING',0
                    UNION ALL SELECT 'RETURN_CREATE','SUCCEEDED',1
                ) a WHERE c.client_id='dash-pos'
                """).update();
        String path = "/api/v1/statistics/dashboard";
        try (var admin = new Browser(); var worker = new Browser(); var restricted = new Browser()) {
            String csrf = loginAdmin(admin);
            String role = jdbc.sql("SELECT CAST(id AS CHAR) FROM `role` WHERE code='INVENTORY_OPERATOR'").query(String.class).single();
            transferEmployee(admin, csrf, worker, "dashboard-inventory", "DASH-TO", List.of(role));
            assertThat(login(restricted, csrf(restricted), "staff", PASSWORD).statusCode()).isEqualTo(200);
            assertError(restricted.send("GET", path, null, null), 403, "FORBIDDEN");
            assertError(worker.send("GET", path + "?locationId=DASH-FROM", null, null), 403, "FORBIDDEN");
            assertError(admin.send("GET", path + "?locationId=DASH-UNKNOWN", null, null), 404, "NOT_FOUND");

            var fromResponse = admin.send("GET", path + "?locationId=DASH-FROM", null, null);
            assertThat(fromResponse.statusCode()).isEqualTo(200);
            var from = body(fromResponse);
            assertThat(from.path("onHandQuantity").asInt()).isEqualTo(10);
            assertThat(from.path("reservedQuantity").asInt()).isEqualTo(4);
            assertThat(from.path("inTransitQuantity").asInt()).isZero();
            assertThat(from.path("defectiveQuantity").asInt()).isEqualTo(2);
            assertThat(from.path("lowStockCount").asInt()).isEqualTo(1);
            assertThat(from.path("pendingApprovalCount").asInt()).isEqualTo(1);
            assertThat(from.path("openIntegrationIssueCount").asInt()).isEqualTo(1);

            var to = body(worker.send("GET", path, null, null));
            assertThat(to.path("onHandQuantity").asInt()).isEqualTo(25);
            assertThat(to.path("inTransitQuantity").asInt()).isEqualTo(4);
            assertThat(to.path("totalNormalQuantity").asInt()).isEqualTo(29);
            assertThat(to.path("pendingApprovalCount").asInt()).isEqualTo(1);
            assertThat(to.path("openIntegrationIssueCount").asInt()).isZero();
            var all = body(admin.send("GET", path, null, null));
            assertThat(all.path("totalNormalQuantity").asLong())
                    .isEqualTo(all.path("onHandQuantity").asLong() + all.path("inTransitQuantity").asLong());
        }
    }

    // 실제 분류 변경의 추적 ID, 조회 권한과 1년 만료 경계를 검증한다.
    @Test
    void searchesRetainedAuditLogsWithDedicatedPermission(
            @Autowired com.soloerp.erp.audit.repository.AuditLog audit) throws Exception {
        String history = "/api/v1/audit-logs";
        jdbc.sql("INSERT INTO location (code,name,type) VALUES ('AUDIT-WH','감사 시험 창고','WAREHOUSE')").update();
        try (var admin = new Browser(); var manager = new Browser(); var reader = new Browser(); var guest = new Browser()) {
            String adminToken = loginAdmin(admin);
            String role = jdbc.sql("SELECT CAST(id AS CHAR) FROM `role` WHERE code='AUDIT_READER'")
                    .query(String.class).single();
            String readerId = transferEmployee(admin, adminToken, reader, "audit-reader", "AUDIT-WH", List.of(role));
            var managerAccess = catalogManager(manager, "AUDIT-CATALOG-MANAGER");
            var creation = write(manager, "POST", "/api/v1/admin/categories", managerAccess.token(),
                    Map.of("code", "AUDIT-CAT", "name", "감사 조회 검증 분류"));
            assertThat(creation.statusCode()).isEqualTo(201);
            String trace = creation.headers().firstValue("X-Trace-Id").orElseThrow();
            String target = body(creation).path("id").asString();
            String query = history + "?traceId=" + trace + "&actorId=" + managerAccess.employeeId()
                    + "&operation=CATEGORY_CREATE&targetId=" + target + "&size=1";

            assertError(guest.send("GET", query, null, null), 401, "UNAUTHENTICATED");
            assertError(admin.send("GET", query, null, null), 403, "FORBIDDEN");
            var response = reader.send("GET", query, null, null);
            assertThat(response.statusCode()).isEqualTo(200);
            var entries = body(response).path("items");
            assertThat(entries.size()).isOne();
            assertThat(entries.get(0).path("traceId").asString()).isEqualTo(trace);
            assertThat(entries.get(0).path("result").asString()).isEqualTo("SUCCESS");
            assertThat(entries.get(0).path("occurredAt").asString()).endsWith("Z");
            assertThat(response.body()).doesNotContain("reason", PASSWORD);
            assertThat(body(response).path("hasNext").asBoolean()).isFalse();
            assertError(reader.send("GET", history + "?from=2025-02-01T12:00:00Z&to=2025-02-01T00:00:00Z",
                    null, null), 400, "VALIDATION_FAILED");

            jdbc.sql("UPDATE audit_log SET occurred_at=UTC_TIMESTAMP(6)-INTERVAL 1 YEAR-INTERVAL 1 DAY WHERE trace_id=:trace")
                    .param("trace", trace).update();
            assertThat(body(reader.send("GET", query, null, null)).path("items").size()).isZero();
            audit.purge();
            assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE trace_id=:trace").param("trace", trace)
                    .query(Long.class).single()).isZero();
            assertThat(jdbc.sql("SELECT COUNT(*) FROM category WHERE code='AUDIT-CAT'").query(Long.class).single()).isOne();

            assertThat(write(admin, "PUT", ADMIN_PATH + "/" + readerId + "/roles", adminToken,
                    Map.of("roleIds", List.of())).statusCode()).isEqualTo(200);
            assertError(reader.send("GET", history, null, null), 403, "FORBIDDEN");
        }
    }


    // 테스트 시작 시점 이후 같은 지표의 증가량을 비교한다.
    private double countChannelAttempts(MeterRegistry metrics, String operation, String outcome) {
        var counter = metrics.find("soloerp.erp.integration.attempts")
                .tags("source", "POS", "operation", operation, "outcome", outcome).counter();
        return counter == null ? 0 : counter.count();
    }

    // 예약·판매·반품 실제 요청의 상태와 추적 ID를 운영자에게만 제공한다.
    @Test
    void recordsAndFiltersChannelAttemptsWithoutStoringSecrets(
            @Autowired com.soloerp.erp.integrationops.repository.IntegrationLog log, @Autowired MeterRegistry metrics)
            throws Exception {
        double reviewBefore = countChannelAttempts(metrics, "RESERVATION_CREATE", "REQUIRES_REVIEW");
        double successBefore = countChannelAttempts(metrics, "RESERVATION_CREATE", "SUCCEEDED");
        jdbc.sql("INSERT INTO location (code,name,type) VALUES ('ATTEMPT-STORE','연동 시험 매장','STORE')").update();
        jdbc.sql("INSERT INTO category (code,name) VALUES ('ATTEMPT-CAT','연동 시험 분류')").update();
        jdbc.sql("INSERT INTO product (name,category_id) SELECT '연동 시험 상품',id FROM category WHERE code='ATTEMPT-CAT'").update();
        jdbc.sql("""
                INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price)
                SELECT id,'ATTEMPT-SKU','네이비','M',1000,2000 FROM product WHERE name='연동 시험 상품'
                """).update();
        jdbc.sql("""
                INSERT INTO inventory (product_variant_id,location_id,on_hand_quantity)
                SELECT v.id,l.id,0 FROM product_variant v CROSS JOIN location l
                WHERE v.sku_code='ATTEMPT-SKU' AND l.code='ATTEMPT-STORE'
                """).update();
        jdbc.sql("""
                INSERT INTO integration_client (client_id,secret_hash,source_system) VALUES ('attempt-pos','hidden-client-hash','POS')
                """).update();
        var token = serviceJwtTokens.issue("attempt-pos", List.of("reservations:write", "sales:write", "returns:write"),
                List.of("ATTEMPT-STORE"), "POS");
        String history = "/api/v1/integration-attempts";
        String transaction = "ATTEMPT-TX";
        String placement = "/api/v1/inventory-reservations";
        var reservation = Map.of("reservationRequestId", "ATTEMPT-RQ", "externalTransactionId", transaction,
                "locationId", "ATTEMPT-STORE", "items", List.of(Map.of("skuId", "ATTEMPT-SKU", "quantity", 2)));
        try (var http = HttpClient.newHttpClient(); var admin = new Browser(); var operator = new Browser()) {
            String csrf = loginAdmin(admin);
            String role = jdbc.sql("SELECT CAST(id AS CHAR) FROM `role` WHERE code='INTEGRATION_OPERATOR'")
                    .query(String.class).single();
            transferEmployee(admin, csrf, operator, "attempt-operator", "ATTEMPT-STORE", List.of(role));
            assertError(admin.send("GET", history, null, null), 403, "FORBIDDEN");

            var rejected = reservationRequest(http, "POST", placement, token, "fixture-do-not-log", reservation);
            assertError(rejected, 409, "INSUFFICIENT_STOCK");
            String trace = rejected.headers().firstValue("X-Trace-Id").orElseThrow();
            jdbc.sql("""
                    UPDATE inventory i JOIN product_variant v ON v.id=i.product_variant_id
                    SET i.on_hand_quantity=9 WHERE v.sku_code='ATTEMPT-SKU'
                    """).update();
            var reserved = reservationRequest(http, "POST", placement, token, "fixture-do-not-log", reservation);
            assertThat(reserved.statusCode()).isEqualTo(201);
            var sale = reservationRequest(http, "POST", "/api/v1/sales", token, "attempt-sale-key",
                    saleRequest(transaction, body(reserved).path("reservationId").asString(), "ATTEMPT-STORE",
                            List.of(saleLine("ATTEMPT-LINE", "ATTEMPT-SKU", 2))));
            assertThat(sale.statusCode()).isEqualTo(201);
            var returned = reservationRequest(http, "POST", "/api/v1/returns", token, "attempt-return-key",
                    Map.of("externalReturnId", "ATTEMPT-RET", "externalTransactionId", transaction,
                            "requestedAt", body(sale).path("confirmedAt").asString(), "items",
                            List.of(Map.of("externalItemId", "ATTEMPT-LINE", "quantity", 1))));
            assertThat(returned.statusCode()).isEqualTo(201);

            assertThat(countChannelAttempts(metrics, "RESERVATION_CREATE", "REQUIRES_REVIEW")).isEqualTo(reviewBefore + 1);
            assertThat(countChannelAttempts(metrics, "RESERVATION_CREATE", "SUCCEEDED")).isEqualTo(successBefore + 1);
            assertThat(metrics.find("soloerp.erp.integration.attempts").meters()).isNotEmpty().allSatisfy(meter ->
                    assertThat(meter.getId().getTags()).extracting(Tag::getKey)
                            .containsExactlyInAnyOrder("source", "operation", "outcome"));

            var attempts = operator.send("GET", history + "?transactionId=" + transaction, null, null);
            assertThat(attempts.statusCode()).isEqualTo(200);
            assertThat(body(attempts).path("items").size()).isEqualTo(4);
            assertThat(attempts.body()).doesNotContain(token, "hidden-client-hash", "fixture-do-not-log");
            var failed = body(operator.send("GET", history + "?traceId=" + trace + "&status=REQUIRES_REVIEW",
                    null, null)).path("items").get(0);
            assertThat(failed.path("attemptCount").asInt()).isEqualTo(1);
            assertThat(body(operator.send("GET", history + "/" + failed.path("id").asString(), null, null))).isEqualTo(failed);
            var success = body(operator.send("GET", history + "?transactionId=" + transaction + "&status=SUCCEEDED",
                    null, null)).path("items");
            for (var item : success) {
                assertThat(item.path("attemptCount").asInt()).isEqualTo(
                        "RESERVATION_CREATE".equals(item.path("operation").asString()) ? 2 : 1);
            }
            assertError(operator.send("GET", history + "?from=2025-02-01T12:00:00Z&to=2025-02-01T00:00:00Z",
                    null, null), 400, "VALIDATION_FAILED");

            jdbc.sql("UPDATE integration_log SET occurred_at=UTC_TIMESTAMP(6)-INTERVAL 91 DAY WHERE trace_id=:trace")
                    .param("trace", trace).update();
            assertError(operator.send("GET", history + "/" + failed.path("id").asString(), null, null), 404, "NOT_FOUND");

            log.purge();
            assertThat(jdbc.sql("SELECT COUNT(*) FROM integration_log WHERE trace_id=:trace").param("trace", trace)
                    .query(Long.class).single()).isZero();
            assertThat(body(operator.send("GET", history + "?transactionId=" + transaction, null, null))
                    .path("items").size()).isEqualTo(3);
        }
    }

    private HttpResponse<String> channelGet(HttpClient client, String path, String token) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(path)).header("Authorization", "Bearer " + token).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    // 채널 자격증명·scope·장소와 5분 만료를 확인하고 직원 인증 경로와 분리한다.
    @Test
    void issuesAndValidatesAnErpServiceToken(@Autowired PasswordEncoder passwords) throws Exception {
        String secret = UUID.randomUUID().toString();
        jdbc.sql("INSERT INTO integration_client (client_id, secret_hash) VALUES ('pos-token-test', :hash)")
                .param("hash", passwords.encode(secret)).update();
        jdbc.sql("""
                INSERT INTO integration_client_scope (integration_client_id, scope)
                SELECT id, 'reservations:write' FROM integration_client WHERE client_id='pos-token-test'
                """).update();
        jdbc.sql("""
                INSERT INTO integration_client_location (integration_client_id, location_id)
                SELECT c.id, l.id FROM integration_client c CROSS JOIN location l
                WHERE c.client_id='pos-token-test' AND l.code='HQ'
                """).update();

        try (var client = HttpClient.newHttpClient()) {
            var valid = tokenRequest(client, secret, "grant_type=client_credentials&scope=reservations%3Awrite");
            assertThat(valid.statusCode()).isEqualTo(200);
            assertThat(valid.headers().firstValue("Cache-Control")).hasValueSatisfying(value -> assertThat(value).contains("no-store"));
            assertThat(valid.headers().allValues("Set-Cookie")).isEmpty();
            var result = body(valid);
            assertThat(result.path("token_type").asString()).isEqualTo("Bearer");
            assertThat(result.path("expires_in").asInt()).isEqualTo(300);
            var rawToken = result.path("access_token").asString();
            var token = serviceJwtTokens.decode(rawToken);
            assertThat(token.getSubject()).isEqualTo("pos-token-test");
            assertThat(token.getClaimAsString("scope")).isEqualTo("reservations:write");
            assertThat(token.getClaimAsStringList("locations")).containsExactly("HQ");
            assertThat(Duration.between(token.getIssuedAt(), token.getExpiresAt())).isEqualTo(Duration.ofMinutes(5));
            assertThat(body(tokenRequest(client, secret, "grant_type=client_credentials&scope=inventory%3Aread"))
                    .path("error").asString()).isEqualTo("invalid_scope");
            var badClient = tokenRequest(client, "incorrect-credential", "grant_type=client_credentials");
            assertThat(badClient.statusCode()).isEqualTo(401);
            assertThat(body(badClient).path("error").asString()).isEqualTo("invalid_client");
            assertThat(badClient.headers().firstValue("WWW-Authenticate")).hasValueSatisfying(value -> assertThat(value).startsWith("Basic"));
            var noBasic = tokenRequest(client, null, "grant_type=client_credentials");
            assertThat(noBasic.statusCode()).isEqualTo(401);
            assertThat(body(tokenRequest(client, secret, "grant_type=client_credentials&scope=a&scope=b"))
                    .path("error").asString()).isEqualTo("invalid_request");
            var staff = client.send(HttpRequest.newBuilder(uri(SESSION_PATH))
                    .header("Authorization", "Bearer " + rawToken).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertError(staff, 401, "UNAUTHENTICATED");

            var now = Instant.now();
            assertThatThrownBy(() -> serviceJwtTokens.decode(signedToken(SERVICE_KEY, SERVICE_ISSUER, "other-api", now.plusSeconds(300))))
                    .isInstanceOf(JwtException.class);
            assertThatThrownBy(() -> serviceJwtTokens.decode(signedToken(SERVICE_KEY, SERVICE_ISSUER, "soloerp-erp", now.minusSeconds(2))))
                    .isInstanceOf(JwtException.class);
            assertThatThrownBy(() -> serviceJwtTokens.decode(signedToken(SERVICE_KEY, "https://other.test.invalid", "soloerp-erp", now.plusSeconds(300))))
                    .isInstanceOf(JwtException.class);
            var foreign = signedToken(rsaKey(), SERVICE_ISSUER, "soloerp-erp", now.plusSeconds(300));
            assertThatThrownBy(() -> serviceJwtTokens.decode(foreign)).isInstanceOf(JwtException.class);
        }
    }

    private HttpResponse<String> tokenRequest(HttpClient client, String secret, String form) throws Exception {
        var request = HttpRequest.newBuilder(uri("/oauth2/token")).header("Content-Type", "application/x-www-form-urlencoded");
        if (secret != null) {
            request.header("Authorization", "Basic " + Base64.getEncoder()
                    .encodeToString(("pos-token-test:" + secret).getBytes(StandardCharsets.UTF_8)));
        }
        return client.send(request.POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String signedToken(KeyPair key, String issuer, String audience, Instant expires) {
        var encoder = NimbusJwtEncoder.withKeyPair((RSAPublicKey) key.getPublic(), (RSAPrivateKey) key.getPrivate()).build();
        var claims = JwtClaimsSet.builder().issuer(issuer).subject("pos-token-test").audience(List.of(audience))
                .expiresAt(expires).claim("client_id", "pos-token-test").claim("scope", "reservations:write").build();
        return encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).type("at+jwt").build(), claims)).getTokenValue();
    }

    private static KeyPair rsaKey() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("테스트 서명 키를 생성할 수 없습니다.", error);
        }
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
            return send(verb, path, csrf, body, null);
        }

        HttpResponse<String> send(String verb, String path, String csrf, String body, String key) throws Exception {
            var request = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(15));
            if (key != null) {
                request.header("Idempotency-Key", key);
            }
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
