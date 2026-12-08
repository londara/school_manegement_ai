package kh.sms.scores.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/**
 * 기간의 마지막 날 (재학 학생 판단 기준).
 * Last day of a test period, which decides who is on the sheet.
 */
// req: S4-T03 (students active at the end of the period)
class PeriodEndTest {

    private static final LocalDate S1_START = LocalDate.of(2026, 11, 1);
    private static final LocalDate S1_END = LocalDate.of(2027, 3, 31);

    @Test
    void monthlyTestEndsWithItsMonthInsideTheSemester() {
        assertThat(ScoreService.periodEnd("MONTHLY_TEST", 12, S1_START, S1_END)).isEqualTo("2026-12-31");
        // January after a November start is in the next calendar year
        assertThat(ScoreService.periodEnd("MONTHLY_TEST", 1, S1_START, S1_END)).isEqualTo("2027-01-31");
        assertThat(ScoreService.periodEnd("MONTHLY_TEST", 2, S1_START, S1_END)).isEqualTo("2027-02-28");
        // a semester ending mid-month cuts the month short
        assertThat(ScoreService.periodEnd("MONTHLY_TEST", 3, S1_START, LocalDate.of(2027, 3, 15)))
                .isEqualTo("2027-03-15");
    }

    @Test
    void examEndsWithTheSemester() {
        assertThat(ScoreService.periodEnd("SEMESTER_EXAM", null, S1_START, S1_END)).isEqualTo(S1_END);
    }
}
