package kh.sms.jobs;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 바이러스 검사 설정.
 * Virus-scan settings ({@code app.files.virus-scan}).
 *
 * @param mode    {@code CLAMD} (default: servers scan unless told otherwise) or {@code NONE} (only the developer
 *                PC / CI profile {@code local}, tests and the dev cluster)
 * @param host    clamd host, e.g. {@code clamav} (the Kubernetes service)
 * @param port    clamd TCP port (3310)
 * @param timeout connect and read timeout for one scan
 */
// req: RISK-022, NFR-SEC-INPUT
@ConfigurationProperties("app.files.virus-scan")
public record VirusScanProperties(
        @DefaultValue("CLAMD") Mode mode,
        @DefaultValue("localhost") String host,
        @DefaultValue("3310") int port,
        @DefaultValue("15s") Duration timeout) {

    /**
     * 검사기 종류 (검사 안 함 / ClamAV).
     * Scanner kind.
     */
    public enum Mode {
        /** No scanning. */
        NONE,
        /** ClamAV daemon over TCP. */
        CLAMD
    }
}
