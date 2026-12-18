package com.soloerp.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class ShopMemberAuthenticationTests {
    private static final String ISSUER = "https://shop.soloerp.invalid";
    private static final String AUDIENCE = "soloerp-shop-customer-api";
    private static final String PROFILE = "/api/v1/auth/session";
    private static final String PASSWORD = "customer-test-2026";
    private static final byte[] TEST_KEY = newKey();

    @Container
    static final MySQLContainer mysql = new MySQLContainer("mysql:8.4").withDatabaseName("shop_auth");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcClient jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", mysql::getJdbcUrl);
        properties.add("spring.datasource.username", mysql::getUsername);
        properties.add("spring.datasource.password", mysql::getPassword);
        properties.add("shop.auth.jwt-key", () -> Base64.getEncoder().encodeToString(TEST_KEY));
    }

    // 실제 MySQL에 회원이 생성되고 현재 JWT만 종료되는지 확인한다.
    @Test
    void registersLogsInAndRevokesOnlyTheCurrentAccessToken() throws Exception {
        var added = send("POST", "/api/v1/members", Map.of(
                "email", "Customer@Example.test", "password", PASSWORD, "displayName", " 검수 회원 "), null);
        assertEquals(201, added.statusCode(), added.body());
        assertNoSessionCookie(added);
        var credentials = json.readTree(added.body());
        var member = credentials.path("member");
        assertEquals("customer@example.test", member.path("email").asString());
        assertEquals("검수 회원", member.path("displayName").asString());
        assertEquals(900, credentials.path("expiresIn").asInt());
        assertEquals("Bearer", credentials.path("tokenType").asString());
        assertNotEquals(PASSWORD, jdbc.sql("SELECT password_hash FROM member WHERE email = 'customer@example.test'")
                .query(String.class).single());
        assertError(send("POST", "/api/v1/members", Map.of(
                "email", "CUSTOMER@example.test", "password", PASSWORD, "displayName", "중복"), null),
                409, "MEMBER_EMAIL_CONFLICT");

        var first = credentials.path("accessToken").asString();
        var second = login("CUSTOMER@example.test");
        assertNotEquals(first, second);
        assertEquals(member, assertProfile(first));
        assertEquals(member, assertProfile(second));

        assertEquals(204, send("DELETE", PROFILE, null, first).statusCode());
        assertEquals(1, jdbc.sql("SELECT COUNT(*) FROM member_token_revocation").query(Integer.class).single());
        assertEquals(401, send("GET", PROFILE, null, first).statusCode());
        assertEquals(member, assertProfile(second));
    }

    // 서명·발급자·대상·만료와 활성 회원 유형이 모두 맞는 경우에만 회원 경로를 허용한다.
    @Test
    void rejectsInvalidClaimsCredentialsAndInactiveMembers() throws Exception {
        var added = send("POST", "/api/v1/members", Map.of(
                "email", "second@example.test", "password", PASSWORD, "displayName", "두 번째 회원"), null);
        assertEquals(201, added.statusCode(), added.body());
        var granted = json.readTree(added.body());
        var memberId = granted.path("member").path("memberId").asString();
        var valid = granted.path("accessToken").asString();
        Instant now = Instant.now();
        assertEquals(401, send("GET", PROFILE, null, null).statusCode());
        assertEquals(401, send("GET", PROFILE, null, sign(newKey(), ISSUER, AUDIENCE, memberId, now.plusSeconds(60))).statusCode());
        assertEquals(401, send("GET", PROFILE, null, sign(TEST_KEY, "https://erp.soloerp.invalid", AUDIENCE, memberId, now.plusSeconds(60))).statusCode());
        assertEquals(401, send("GET", PROFILE, null, sign(TEST_KEY, ISSUER, "soloerp-erp-api", memberId, now.plusSeconds(60))).statusCode());
        assertEquals(401, send("GET", PROFILE, null, sign(TEST_KEY, ISSUER, AUDIENCE, memberId, now.minusSeconds(1))).statusCode());
        assertEquals(401, send("GET", PROFILE, null, sign(TEST_KEY, ISSUER, AUDIENCE, "0", now.plusSeconds(60))).statusCode());
        assertError(send("POST", "/api/v1/auth/sessions", Map.of("email", "second@example.test", "password", "wrong"), null),
                401, "INVALID_CREDENTIALS");
        assertError(send("POST", "/api/v1/auth/sessions", Map.of("email", "absent@example.test", "password", "wrong"), null),
                401, "INVALID_CREDENTIALS");
        assertError(send("POST", "/api/v1/members", Map.of("email", "bad@example.test", "password", "short", "displayName", " "), null),
                400, "VALIDATION_FAILED");

        jdbc.sql("UPDATE member SET active = FALSE WHERE email = 'second@example.test'").update();
        assertEquals(401, send("GET", PROFILE, null, valid).statusCode());
        assertError(send("POST", "/api/v1/auth/sessions", Map.of("email", "second@example.test", "password", PASSWORD), null),
                401, "INVALID_CREDENTIALS");
    }

    private String login(String email) throws Exception {
        var result = send("POST", "/api/v1/auth/sessions", Map.of("email", email, "password", PASSWORD), null);
        assertEquals(200, result.statusCode(), result.body());
        assertNoSessionCookie(result);
        return json.readTree(result.body()).path("accessToken").asString();
    }

    private JsonNode assertProfile(String jwt) throws Exception {
        var result = send("GET", PROFILE, null, jwt);
        assertEquals(200, result.statusCode(), result.body());
        assertFalse(result.body().contains("password"));
        return json.readTree(result.body());
    }

    private void assertError(HttpResponse<String> result, int status, String code) throws Exception {
        assertEquals(status, result.statusCode(), result.body());
        assertEquals(code, json.readTree(result.body()).path("code").asString());
        assertFalse(result.body().contains(PASSWORD));
    }

    private static void assertNoSessionCookie(HttpResponse<String> result) {
        assertTrue(result.headers().allValues("Set-Cookie").isEmpty());
        assertEquals("no-store", result.headers().firstValue("Cache-Control").orElseThrow());
    }

    private HttpResponse<String> send(String method, String path, Map<String, String> body, String bearer) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        if (body != null) {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static byte[] newKey() {
        var bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }

    // 테스트 키로 서명한 토큰은 각 보안 조건을 한 가지씩 위반하도록 만든다.
    private String sign(byte[] key, String issuer, String audience, String subject, Instant expiresAt) {
        var encoder = NimbusJwtEncoder.withSecretKey(new SecretKeySpec(key, "HmacSHA256"))
                .algorithm(MacAlgorithm.HS256).build();
        var claims = JwtClaimsSet.builder().issuer(issuer).audience(List.of(audience))
                .subject(subject).id(UUID.randomUUID().toString())
                .issuedAt(expiresAt.minusSeconds(900)).notBefore(expiresAt.minusSeconds(900))
                .expiresAt(expiresAt).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }
}