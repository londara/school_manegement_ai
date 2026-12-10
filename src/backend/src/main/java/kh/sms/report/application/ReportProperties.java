package kh.sms.report.application;

import java.time.Duration;
import java.time.LocalTime;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 보고서 설정 ({@code app.reports.*}).
 * Report settings ({@code app.reports.*}).
 *
 * @param nightlyEnabled queue the nightly refresh from this process (tests: off, they run it by hand)
 * @param refreshAt      Cambodia time after which the nightly refresh is queued (must finish before 06:00)
 * @param checkInterval  how often the scheduler looks whether tonight's refresh is queued
 * @param todayCacheTtl  how long the school dashboard's live "today" figures are kept (PM 2026-12-10: ~1 minute)
 */
// req: FR-RPT-005, S7-T07, PM 2026-12-10 (today live, the rest nightly)
@ConfigurationProperties("app.reports")
public record ReportProperties(
        @DefaultValue("true") boolean nightlyEnabled,
        @DefaultValue("01:00") LocalTime refreshAt,
        @DefaultValue("5m") Duration checkInterval,
        @DefaultValue("60s") Duration todayCacheTtl) {
}
