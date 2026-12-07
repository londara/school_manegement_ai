package kh.sms.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import kh.sms.shared.web.RequestIds;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

/**
 * 모니터링 엔드포인트 테스트: 상태 확인·Prometheus 지표는 내부 관리 포트에서만 제공된다.
 * Monitoring endpoints: health probes and Prometheus metrics are served only on the internal
 * management port, never on the public API port (threat model §3).
 */
// req: S1-T16, FR-OPS-003, NFR-OPS-MON, API-SYS-01/02
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "management.server.port=0")
@ActiveProfiles("test")
class ObservabilityTest {

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    private int apiPort;

    @LocalManagementPort
    private int managementPort;

    private HttpResponse<String> get(int port, String path) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void livenessAndReadinessAreUp() throws Exception {
        assertThat(get(managementPort, "/actuator/health/liveness").body()).contains("\"UP\"");
        assertThat(get(managementPort, "/actuator/health/readiness").body()).contains("\"UP\"");
    }

    @Test
    void prometheusMetricsAreExposedOnManagementPort() throws Exception {
        HttpResponse<String> metrics = get(managementPort, "/actuator/prometheus");
        assertThat(metrics.statusCode()).isEqualTo(200);
        assertThat(metrics.body()).contains("jvm_memory_used_bytes");
    }

    @Test
    void managementEndpointsAreNotOnTheApiPort() throws Exception {
        HttpResponse<String> response = get(apiPort, "/actuator/prometheus");
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.headers().firstValue(RequestIds.HEADER)).isPresent();
    }

    @Test
    void healthDoesNotShowDetails() throws Exception {
        assertThat(get(managementPort, "/actuator/health").body()).doesNotContain("components", "h2", "jdbc");
    }
}
