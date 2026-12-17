package com.soloerp.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

@Testcontainers
@ActiveProfiles("shop-metrics")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0", "management.prometheus.metrics.export.enabled=true"})
class ShopMetricsIntegrationTests {
    private static final String READER = "metrics-fixture";
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String PATH = "/actuator/prometheus";

    @Container
    static final MySQLContainer database = new MySQLContainer("mysql:8.4").withDatabaseName("shop_metrics_test");

    @LocalServerPort
    int appPort;

    @LocalManagementPort
    int managementPort;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", database::getJdbcUrl);
        registry.add("spring.datasource.username", database::getUsername);
        registry.add("spring.datasource.password", database::getPassword);
        registry.add("SHOP_METRICS_USERNAME", () -> READER);
        registry.add("SHOP_METRICS_PASSWORD", () -> PASSWORD);
    }

    // 관리 포트의 전용 계정만 지표를 읽고 업무 포트와 비공개 Actuator 경로는 계속 보호한다.
    @Test
    void exposesPrometheusOnlyOnTheManagementPortWithReaderCredentials() throws Exception {
        assertThat(managementPort).isNotEqualTo(appPort);
        try (var client = HttpClient.newHttpClient()) {
            assertThat(request(client, appPort, "/livez", "GET", null).statusCode()).isEqualTo(200);
            assertThat(request(client, appPort, "/readyz", "GET", null).statusCode()).isEqualTo(200);
            assertThat(request(client, managementPort, "/actuator/health", "GET", null).statusCode()).isEqualTo(200);
            assertThat(request(client, managementPort, PATH, "GET", null).statusCode()).isEqualTo(401);
            assertThat(request(client, managementPort, PATH, "GET", basic("incorrect")).statusCode()).isEqualTo(401);

            assertThat(request(client, appPort, "/api/v1/products?size=101", "GET", null).statusCode()).isEqualTo(400);
            assertThat(request(client, appPort, "/api/v1/products?size=101", "HEAD", null).statusCode()).isEqualTo(400);

            String authorization = basic(PASSWORD);
            var scrape = request(client, managementPort, PATH, "GET", authorization);
            assertThat(scrape.statusCode()).as("관리 포트 응답 헤더 %s", scrape.headers().map().keySet()).isEqualTo(200);
            assertThat(scrape.body()).contains("jvm_memory_used_bytes", "hikaricp_connections", "http_server_requests_seconds_bucket")
                    .contains("application=\"soloerp-shop\"").doesNotContain(PASSWORD);
            assertThat(scrape.headers().firstValue("Set-Cookie")).isEmpty();
            assertThat(request(client, managementPort, PATH, "POST", authorization).statusCode()).isEqualTo(403);
            assertThat(request(client, managementPort, "/actuator/env", "GET", authorization).statusCode()).isNotEqualTo(200);
            assertThat(request(client, appPort, PATH, "GET", authorization).statusCode()).isNotEqualTo(200);
            assertThat(request(client, appPort, "/api/v1/orders", "GET", authorization).statusCode()).isEqualTo(401);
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
