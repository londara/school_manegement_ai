package kh.sms.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 대시보드와 알림이 쓰는 메트릭 형식.
 * The metrics carry the labels the dashboard and the alert rules select on, and request times have the buckets p95 is
 * computed from (NFR-OPS-MON, NFR-PERF-01).
 */
// req: NFR-OPS-MON, NFR-PERF-01
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MetricsConfigTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private MeterRegistry meters;

    @Test
    void requestTimesHaveTheAppLabelAndFixedBuckets() throws Exception {
        mvc.perform(get("/api/v1/auth/me"));
        Timer timer = meters.find("http.server.requests").tag("app", MetricsConfig.APP).tag("process", "api").timer();
        assertThat(timer).isNotNull();
        assertThat(timer.takeSnapshot().histogramCounts()).hasSize(8);
    }
}
