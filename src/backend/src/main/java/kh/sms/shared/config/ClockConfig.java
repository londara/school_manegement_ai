package kh.sms.shared.config;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 시스템 시계 (테스트에서 교체 가능).
 * The system clock as a bean, so tests can move time (job retries, link expiry).
 */
// req: TEST-PLAN §3 (deterministic tests)
@Configuration(proxyBeanMethods = false)
public class ClockConfig {

    /**
     * UTC 시스템 시계.
     * The UTC system clock.
     *
     * @return the clock
     */
    @Bean
    @ConditionalOnMissingBean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
