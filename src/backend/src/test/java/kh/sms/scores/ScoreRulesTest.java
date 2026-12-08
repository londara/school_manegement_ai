package kh.sms.scores;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import kh.sms.scores.application.ScoreService;
import kh.sms.scores.application.ScoreService.Entry;
import kh.sms.scores.application.ScoreService.RowProblem;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import org.junit.jupiter.api.Test;

/**
 * 성적 행 검증 규칙 (DB 없음).
 * Row rules of a score sheet without the database: shared by the API and the Excel import.
 */
// req: BR-031, BR-033, PM 2026-12-08 (2 decimals), S4-T03
class ScoreRulesTest {

    private static final BigDecimal MAX = new BigDecimal("50.00");

    private static List<RowProblem> check(Entry... entries) {
        return ScoreService.check(List.of(entries), MAX, 2);
    }

    private static Entry score(long id, String value) {
        return new Entry(id, new BigDecimal(value), null);
    }

    @Test
    void validRowsPass() {
        assertThat(check(score(1, "0"), score(2, "50"), score(3, "49.99"), score(4, "12.50"),
                new Entry(5, null, true), new Entry(6, new BigDecimal("1.5E1"), false))).isEmpty();
    }

    @Test
    void edgesOfTheRange() {
        assertThat(check(score(1, "50.01"))).singleElement().satisfies(p -> {
            assertThat(p.code()).isEqualTo(ErrorCode.SCORE_OUT_OF_RANGE);
            assertThat(p.violation().code()).isEqualTo(FieldErrorCode.MAX_EXCEEDED);
            assertThat(p.violation().args()).containsEntry("max", "50");
        });
        assertThat(check(score(1, "-0.01"))).singleElement()
                .satisfies(p -> assertThat(p.violation().code()).isEqualTo(FieldErrorCode.MIN_VALUE));
    }

    @Test
    void decimalsAbsentAndDuplicates() {
        assertThat(check(score(1, "10.125")).getFirst().code()).isEqualTo(ErrorCode.SCORE_TOO_MANY_DECIMALS);
        assertThat(check(score(1, "10.100")).isEmpty()).isTrue();   // trailing zeros do not count
        assertThat(check(new Entry(1, BigDecimal.ONE, true)).getFirst().code()).isEqualTo(ErrorCode.SCORE_WITH_ABSENT);
        assertThat(check(new Entry(1, null, false)).getFirst().code()).isEqualTo(ErrorCode.SCORE_REQUIRED);
        assertThat(check(new Entry(1, null, null)).getFirst().code()).isEqualTo(ErrorCode.SCORE_REQUIRED);
        List<RowProblem> dup = check(score(7, "1"), score(7, "2"));
        assertThat(dup).singleElement().satisfies(p -> {
            assertThat(p.index()).isEqualTo(1);
            assertThat(p.violation().field()).isEqualTo("scores[1].enrollmentId");
        });
    }

    @Test
    void everyBadRowIsReportedInOrder() {
        assertThat(check(score(1, "60"), score(2, "10"), new Entry(3, null, false)))
                .extracting(RowProblem::index).containsExactly(0, 2);
    }
}
