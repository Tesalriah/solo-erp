package com.soloerp.erp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import com.soloerp.erp.integrationops.service.ChannelAttempts;
import com.soloerp.erp.web.ApiProblem;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

@Testcontainers
@ActiveProfiles("erp-metrics")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0", "management.prometheus.metrics.export.enabled=true"})
class ErpMetricsIntegrationTests {
    private static final String READER = "metrics-fixture";
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String PATH = "/actuator/prometheus";

    @Container
    static final MySQLContainer database = new MySQLContainer("mysql:8.4").withDatabaseName("erp_metrics_test");

    @LocalServerPort
    int appPort;

    @LocalManagementPort
    int managementPort;

    @Autowired
    ChannelAttempts attempts;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", database::getJdbcUrl);
        registry.add("spring.datasource.username", database::getUsername);
        registry.add("spring.datasource.password", database::getPassword);
        registry.add("ERP_METRICS_USERNAME", () -> READER);
        registry.add("ERP_METRICS_PASSWORD", () -> PASSWORD);
    }

    // 관리 포트의 전용 계정만 지표를 읽고 업무 포트와 비공개 Actuator 경로는 계속 보호한다.
    @Test
    void exposesPrometheusOnlyOnTheManagementPortWithReaderCredentials() throws Exception {
        assertThat(managementPort).isNotEqualTo(appPort);
        var channel = Jwt.withTokenValue("metrics-fixture-token").header("alg", "RS256").subject("metrics-fixture-client")
                .claim("source_system", "SHOP").build();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> attempts.track(channel, ChannelAttempts.Operation.RETURN_CREATE,
                "metrics-fixture-transaction", "metrics-fixture-trace", () -> {
                    throw new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE, "UNAVAILABLE", "임시 오류");
                })).isInstanceOf(ApiProblem.class);
        try (var client = HttpClient.newHttpClient()) {
            assertThat(request(client, appPort, "/livez", "GET", null).statusCode()).isEqualTo(200);
            assertThat(request(client, appPort, "/readyz", "GET", null).statusCode()).isEqualTo(200);
            assertThat(request(client, managementPort, "/actuator/health", "GET", null).statusCode()).isEqualTo(200);
            assertThat(request(client, managementPort, PATH, "GET", null).statusCode()).isEqualTo(401);
            assertThat(request(client, managementPort, PATH, "GET", basic("incorrect")).statusCode()).isEqualTo(401);

            String authorization = basic(PASSWORD);
            var scrape = request(client, managementPort, PATH, "GET", authorization);
            assertThat(scrape.statusCode()).as("관리 포트 응답 헤더 %s", scrape.headers().map().keySet()).isEqualTo(200);
            assertThat(scrape.body()).contains("jvm_memory_used_bytes", "hikaricp_connections", "http_server_requests_seconds_bucket")
                    .contains("application=\"erp\"").doesNotContain(PASSWORD);
            assertThat(scrape.body()).contains("soloerp_erp_integration_attempts_total", "source=\"SHOP\"",
                    "operation=\"RETURN_CREATE\"", "outcome=\"RETRY_PENDING\"")
                    .doesNotContain("metrics-fixture-token", "metrics-fixture-client", "metrics-fixture-transaction", "metrics-fixture-trace");
            assertThat(scrape.headers().firstValue("Set-Cookie")).isEmpty();
            assertThat(request(client, managementPort, PATH, "POST", authorization).statusCode()).isEqualTo(403);
            assertThat(request(client, managementPort, "/actuator/env", "GET", authorization).statusCode()).isNotEqualTo(200);
            assertThat(request(client, appPort, PATH, "GET", authorization).statusCode()).isNotEqualTo(200);
            assertThat(request(client, appPort, "/api/v1/auth/session", "GET", authorization).statusCode()).isEqualTo(401);
        }
    }

    private static String basic(String password) {
        return "Basic " + Base64.getEncoder().encodeToString((READER + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    private static HttpResponse<String> request(HttpClient client, int port, String path, String method, String authorization)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return client.send(request.method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
    }
}
