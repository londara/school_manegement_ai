package kh.sms.report.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * 야간 집계 실행 상태.
 * The status of a nightly report run (reviews MN-08 and N-06): a few unreadable class S values no longer fail every
 * run, many still do, and a failed school always does.
 */
// req: MN-08, N-06
class ReportRefreshStatusTest {

    @Test
    void aCleanRunSucceeds() {
        assertThat(ReportRefreshJob.status(0, 0, 5000)).isEqualTo("SUCCEEDED");
        assertThat(ReportRefreshJob.status(0, 0, 0)).isEqualTo("SUCCEEDED");
    }

    @Test
    void upToOnePercentUnreadableIsPartial() {
        assertThat(ReportRefreshJob.status(0, 1, 5000)).isEqualTo("PARTIAL");
        assertThat(ReportRefreshJob.status(0, 50, 5000)).isEqualTo("PARTIAL");
    }

    @Test
    void moreThanOnePercentUnreadableFails() {
        // a bad key rotation makes many values unreadable at once: the run must not look fine
        assertThat(ReportRefreshJob.status(0, 51, 5000)).isEqualTo("FAILED");
        assertThat(ReportRefreshJob.status(0, 1, 3)).isEqualTo("FAILED");
    }

    @Test
    void aFailedSchoolFailsTheRun() {
        assertThat(ReportRefreshJob.status(1, 0, 5000)).isEqualTo("FAILED");
    }
}
