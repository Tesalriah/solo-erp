package com.soloerp.pos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import com.soloerp.pos.monitoring.PosOutboxMetrics;
import com.soloerp.pos.sales.repository.PosSaleOutbox;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

@Testcontainers
@ActiveProfiles("pos-metrics")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0", "management.prometheus.metrics.export.enabled=true",
        "pos.sales.retry-enabled=false", "pos.metrics.outbox-sample-delay-ms=250"})
class PosMetricsIntegrationTests {
    private static final String READER = "metrics-fixture";
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String PATH = "/actuator/prometheus";

    @Container
    static final MySQLContainer database = new MySQLContainer("mysql:8.4").withDatabaseName("pos_metrics_test");

    @LocalServerPort
    int appPort;

    @LocalManagementPort
    int managementPort;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PosOutboxMetrics outboxMetrics;

    @MockitoSpyBean
    PosSaleOutbox outbox;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", database::getJdbcUrl);
        registry.add("spring.datasource.username", database::getUsername);
        registry.add("spring.datasource.password", database::getPassword);
        registry.add("POS_METRICS_USERNAME", () -> READER);
        registry.add("POS_METRICS_PASSWORD", () -> PASSWORD);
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

            String authorization = basic(PASSWORD);
            var scrape = request(client, managementPort, PATH, "GET", authorization);
            assertThat(scrape.statusCode()).as("관리 포트 응답 헤더 %s", scrape.headers().map().keySet()).isEqualTo(200);
            assertThat(scrape.body()).contains("jvm_memory_used_bytes", "hikaricp_connections", "http_server_requests_seconds_bucket")
                    .contains("application=\"soloerp-pos\"").doesNotContain(PASSWORD);
            assertThat(scrape.headers().firstValue("Set-Cookie")).isEmpty();
            assertThat(request(client, managementPort, PATH, "POST", authorization).statusCode()).isEqualTo(403);
            assertThat(request(client, managementPort, "/actuator/env", "GET", authorization).statusCode()).isNotEqualTo(200);
            assertThat(request(client, appPort, PATH, "GET", authorization).statusCode()).isNotEqualTo(200);
            assertThat(request(client, appPort, "/api/v1/auth/session", "GET", authorization).statusCode()).isEqualTo(401);
        }
    }

    // 완료 건과 다른 이벤트를 제외하고, DB 오류는 비어 있는 대기열과 구분한다.
    @Test
    void exportsOpenSalesOutboxCountsAndAnUnknownStateOnSamplingFailure() throws Exception {
        verify(outbox, timeout(3000).atLeastOnce()).openCounts();
        jdbc.sql("""
                INSERT INTO integration_outbox (event_id, external_transaction_id, event_type, payload, status, created_at)
                VALUES
                    ('metrics-pending','private-transaction','SALE_CONFIRM',JSON_OBJECT('paymentId','private-payment'),'PENDING',UTC_TIMESTAMP(6)),
                    ('metrics-processing','private-transaction','SALE_CONFIRM',JSON_OBJECT(),'PROCESSING',UTC_TIMESTAMP(6)),
                    ('metrics-retry','private-transaction','SALE_CONFIRM',JSON_OBJECT(),'RETRY_PENDING',UTC_TIMESTAMP(6)),
                    ('metrics-review','private-transaction','SALE_CONFIRM',JSON_OBJECT(),'REQUIRES_REVIEW',UTC_TIMESTAMP(6)),
                    ('metrics-completed','private-transaction','SALE_CONFIRM',JSON_OBJECT(),'SUCCEEDED',UTC_TIMESTAMP(6)),
                    ('metrics-other','private-transaction','REFUND_CONFIRM',JSON_OBJECT(),'PENDING',UTC_TIMESTAMP(6))
                """).update();
        try (var client = HttpClient.newHttpClient()) {
            outboxMetrics.refresh();
            var counted = request(client, managementPort, PATH, "GET", basic(PASSWORD));
            assertThat(counted.statusCode()).isEqualTo(200);
            for (var state : PosSaleOutbox.OpenState.values()) {
                assertThat(outboxGauge(counted.body(), state.name())).isEqualTo(1);
            }
            assertThat(counted.body()).doesNotContain("metrics-pending", "private-transaction", "private-payment",
                    "status=\"SUCCEEDED\"");

            jdbc.sql("UPDATE integration_outbox SET status='SUCCEEDED' WHERE event_id='metrics-pending'").update();
            outboxMetrics.refresh();
            assertThat(outboxGauge(request(client, managementPort, PATH, "GET", basic(PASSWORD)).body(), "PENDING"))
                    .isZero();

            doThrow(new DataAccessResourceFailureException("시험 DB 조회 실패")).when(outbox).openCounts();
            outboxMetrics.refresh();
            var unavailable = request(client, managementPort, PATH, "GET", basic(PASSWORD));
            assertThat(unavailable.statusCode()).isEqualTo(200);
            assertThat(outboxGauge(unavailable.body(), "PENDING")).isNaN();
        }
    }

    private static double outboxGauge(String scrape, String status) {
        String sample = scrape.lines().filter(line -> line.startsWith("soloerp_pos_outbox_events{")
                        && line.contains("status=\"" + status + "\""))
                .findFirst().orElseThrow();
        return Double.parseDouble(sample.substring(sample.lastIndexOf(' ') + 1));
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
