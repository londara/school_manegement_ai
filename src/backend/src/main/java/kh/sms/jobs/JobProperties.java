package kh.sms.jobs;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 백그라운드 작업 설정 ({@code app.jobs.*}).
 * Background job settings ({@code app.jobs.*}).
 *
 * @param enabled      run the worker loop in this process; {@code null} = only in the worker process
 * @param pollInterval wait between polls when the queue is empty
 * @param concurrency  jobs one process runs at the same time
 * @param stuckAfter   a RUNNING job without heartbeat for this long is retried (its worker died)
 * @param retryBase    first retry delay; doubles each attempt
 * @param retryMax     longest retry delay
 * @param maxAttempts  attempts before a job is FAILED (per job type it may be lower)
 */
// req: FR-OPS-002, ADR-007 (amended: PostgreSQL queue)
@ConfigurationProperties("app.jobs")
public record JobProperties(
        Boolean enabled,
        @DefaultValue("1s") Duration pollInterval,
        @DefaultValue("8") int concurrency,
        @DefaultValue("5m") Duration stuckAfter,
        @DefaultValue("30s") Duration retryBase,
        @DefaultValue("30m") Duration retryMax,
        @DefaultValue("3") int maxAttempts) {

    /**
     * 재시도 대기 시간 (지수 증가, 상한 있음).
     * Delay before retry number {@code attempt} (exponential, capped).
     *
     * @param attempt attempts made so far (1 = first try failed)
     * @return the delay
     */
    // req: ADR-007 #4
    public Duration retryDelay(int attempt) {
        long base = retryBase.toMillis();
        long delay = base << Math.min(Math.max(attempt - 1, 0), 20);
        return Duration.ofMillis(Math.min(delay, retryMax.toMillis()));
    }
}
