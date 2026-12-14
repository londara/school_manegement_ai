package kh.sms.shared.config;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import java.time.Duration;
import java.util.Locale;
import org.springframework.boot.micrometer.metrics.autoconfigure.MeterRegistryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 메트릭 공통 설정: 앱 라벨과 응답 시간 구간.
 * Metric settings shared by the dashboard and the alert rules ({@code src/infra/monitoring/alerts.yaml}).
 *
 * <ul>
 *   <li>Every metric carries {@code app="school-management"} and {@code process} (api or worker): the dashboard and
 *       the alerts select on them.</li>
 *   <li>Request times get a few fixed buckets (50 ms … 5 s) so p95 can be computed ({@code histogram_quantile}) for
 *       the 500 ms target (NFR-PERF). A fixed short list, not the full percentile histogram, keeps the number of
 *       series small at 10,000+ schools.</li>
 * </ul>
 */
// req: NFR-OPS-MON, NFR-PERF-01
@Configuration(proxyBeanMethods = false)
public class MetricsConfig {

    /** Value of the {@code app} label. */
    public static final String APP = "school-management";

    /**
     * 공통 라벨.
     * Adds the common labels.
     *
     * @param app process type
     * @return the customizer
     */
    @Bean
    MeterRegistryCustomizer<io.micrometer.core.instrument.MeterRegistry> commonTags(AppProperties app) {
        return registry -> registry.config().commonTags("app", APP,
                "process", app.process().name().toLowerCase(Locale.ROOT));
    }

    /**
     * 응답 시간 구간.
     * Fixed buckets for request times.
     *
     * @return the filter
     */
    @Bean
    MeterFilter requestTimeBuckets() {
        return new MeterFilter() {
            @Override
            public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
                if (!"http.server.requests".equals(id.getName())) {
                    return config;
                }
                return DistributionStatisticConfig.builder()
                        .serviceLevelObjectives(nanos(50), nanos(100), nanos(200), nanos(300), nanos(500),
                                nanos(1000), nanos(2000), nanos(5000))
                        .build().merge(config);
            }
        };
    }

    private static double nanos(long millis) {
        return Duration.ofMillis(millis).toNanos();
    }
}
