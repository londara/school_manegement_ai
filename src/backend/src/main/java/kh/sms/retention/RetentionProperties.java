package kh.sms.retention;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 보존 기간 ({@code app.retention.*}).
 * How long data is kept before the nightly retention job removes it (NFR-OPS-RET).
 *
 * @param notifications   notifications (PM 2026-12-10: 1 year, ADR-010 #13)
 * @param loginHistory    login history
 * @param sessions        sessions, after they expired or were ended
 * @param codes           one-time codes, after they expired
 * @param files           import uploads, import reports, exports and report book PDFs
 * @param guardianContact a guardian's contact data, after the last linked student left
 * @param batchSize       rows per delete (small batches never lock big tables)
 */
// req: NFR-OPS-RET, S7-T09
@ConfigurationProperties("app.retention")
public record RetentionProperties(
        @DefaultValue("365d") Duration notifications,
        @DefaultValue("365d") Duration loginHistory,
        @DefaultValue("30d") Duration sessions,
        @DefaultValue("30d") Duration codes,
        @DefaultValue("30d") Duration files,
        @DefaultValue("365d") Duration guardianContact,
        @DefaultValue("1000") int batchSize) {
}
