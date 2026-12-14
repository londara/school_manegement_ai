package kh.sms.scores.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import kh.sms.scores.domain.ResultCalculator.Band;
import kh.sms.scores.domain.ResultCalculator.Figures;
import kh.sms.scores.domain.ResultCalculator.IncompleteScoresException;
import kh.sms.scores.domain.ResultCalculator.Ranked;
import kh.sms.scores.domain.ResultCalculator.Settings;
import kh.sms.scores.domain.ResultCalculator.StudentMarks;
import kh.sms.scores.domain.ResultCalculator.SubjectRule;
import kh.sms.scores.domain.ResultCalculator.TieRule;
import kh.sms.scores.domain.ResultCalculator.Weights;
import org.junit.jupiter.api.Test;

/**
 * 성적 계산 정답 테스트 (손으로 계산한 기대값).
 * Known-answer tests of the result arithmetic: every expected value is worked out by hand in the comment next to
 * it. Covers coefficients, a subject not counted, absent = 0 (and the other setting), rounding half up at .005,
 * ties 1, 2, 2, 4 (and dense), ties created by rounding, the semester and year formulas and mention band edges.
 */
// req: FR-RES-001, BR-035..037, AMB-003, PM 2026-12-08, S4-T05
class ResultCalculatorTest {

    private static final long KHM = 1;
    private static final long MATH = 2;
    private static final long SCI = 3;
    private static final long PE = 4;

    private static final List<SubjectRule> CURRICULUM = List.of(
            new SubjectRule(KHM, d("50"), d("2"), true),
            new SubjectRule(MATH, d("50"), d("2"), true),
            new SubjectRule(SCI, d("50"), d("1"), true),
            new SubjectRule(PE, d("50"), d("1"), false));   // not counted in the average

    private static final ResultCalculator CALC = new ResultCalculator(Settings.defaults());

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    /** Marks from pairs subject → score text, "A" = absent. */
    private static StudentMarks marks(long enrollment, Object... pairs) {
        Map<Long, BigDecimal> scores = new HashMap<>();
        Set<Long> absent = new java.util.HashSet<>();
        for (int i = 0; i < pairs.length; i += 2) {
            long subject = (Long) pairs[i];
            String v = (String) pairs[i + 1];
            if ("A".equals(v)) {
                absent.add(subject);
            } else {
                scores.put(subject, d(v));
            }
        }
        return new StudentMarks(enrollment, scores, absent);
    }

    private static Figures fig(long id, String avg) {
        return new Figures(id, d(avg), d(avg), d(avg));
    }

    @Test
    void periodUsesCoefficientsAndLeavesOutUncountedSubjects() {
        List<Figures> f = CALC.period(CURRICULUM, List.of(
                // 40×2 + 45×2 + 30×1 = 200; ÷ (2+2+1) = 40.00; 200 ÷ (50×5) × 100 = 80.00; PE ignored
                marks(1, KHM, "40", MATH, "45", SCI, "30", PE, "50"),
                // Khmer absent = 0: 0 + 50×2 + 50 = 150; ÷ 5 = 30.00; 150 ÷ 250 = 60.00 %
                marks(2, KHM, "A", MATH, "50", SCI, "50", PE, "A")));
        assertThat(f.get(0)).isEqualTo(new Figures(1, d("200.00"), d("40.00"), d("80.00")));
        assertThat(f.get(1)).isEqualTo(new Figures(2, d("150.00"), d("30.00"), d("60.00")));
    }

    @Test
    void absentLeftOutWhenTheSettingSaysSo() {
        ResultCalculator calc = new ResultCalculator(new Settings(2, false, TieRule.SKIP,
                Weights.EQUAL, Weights.EQUAL));
        // Khmer left out: (50×2 + 50) ÷ (2+1) = 50.00; 150 ÷ (50×3) = 100.00 %
        assertThat(calc.period(CURRICULUM, List.of(marks(2, KHM, "A", MATH, "50", SCI, "50"))).getFirst())
                .isEqualTo(new Figures(2, d("150.00"), d("50.00"), d("100.00")));
        // absent from everything: no coefficients left, all zero
        assertThat(calc.period(CURRICULUM, List.of(marks(3, KHM, "A", MATH, "A", SCI, "A"))).getFirst())
                .isEqualTo(new Figures(3, d("0.00"), d("0.00"), d("0.00")));
    }

    @Test
    void roundsHalfUpAtFiveThousandths() {
        List<SubjectRule> two = List.of(new SubjectRule(KHM, d("20"), d("1"), true),
                new SubjectRule(MATH, d("20"), d("1"), true));
        // (10.01 + 10.00) ÷ 2 = 10.005 → 10.01 (half up; half even would give 10.00)
        // percent: 20.01 ÷ 40 × 100 = 50.025 → 50.03
        assertThat(CALC.period(two, List.of(marks(1, KHM, "10.01", MATH, "10.00"))).getFirst())
                .isEqualTo(new Figures(1, d("20.01"), d("10.01"), d("50.03")));
        // (10.00 + 9.99) ÷ 2 = 9.995 → 10.00
        assertThat(CALC.period(two, List.of(marks(1, KHM, "10.00", MATH, "9.99"))).getFirst().average())
                .isEqualTo(d("10.00"));
        // three subjects: 30.01 ÷ 3 = 10.00333… → 10.00
        List<SubjectRule> three = List.of(new SubjectRule(KHM, d("20"), d("1"), true),
                new SubjectRule(MATH, d("20"), d("1"), true), new SubjectRule(SCI, d("20"), d("1"), true));
        assertThat(CALC.period(three, List.of(marks(1, KHM, "10", MATH, "10", SCI, "10.01"))).getFirst().average())
                .isEqualTo(d("10.00"));
    }

    @Test
    void missingScoresAreRefused() {
        assertThatThrownBy(() -> CALC.period(CURRICULUM, List.of(
                marks(1, KHM, "40", MATH, "45", SCI, "30"),
                marks(2, KHM, "40", SCI, "30"))))   // no maths, not absent either
                .isInstanceOf(IncompleteScoresException.class)
                .satisfies(e -> assertThat(((IncompleteScoresException) e).subjectIds()).containsExactly(MATH));
        // an uncounted subject may be missing
        assertThat(CALC.period(CURRICULUM, List.of(marks(1, KHM, "40", MATH, "45", SCI, "30")))).hasSize(1);
    }

    @Test
    void tiesShareARankAndTheNextIsSkipped() {
        List<Ranked> r = CALC.rank(List.of(fig(1, "12.50"), fig(2, "15.00"), fig(3, "10.00"), fig(4, "12.5")),
                List.of());
        assertThat(r).extracting(Ranked::enrollmentId).containsExactly(2L, 1L, 4L, 3L);
        assertThat(r).extracting(Ranked::rank).containsExactly(1, 2, 2, 4);
        assertThat(r).extracting(Ranked::classSize).containsOnly(4);
        ResultCalculator dense = new ResultCalculator(Settings.parse("2", "true", "DENSE", "1,1", "1,1"));
        assertThat(dense.rank(List.of(fig(1, "12.50"), fig(2, "15.00"), fig(3, "10.00"), fig(4, "12.50")), List.of()))
                .extracting(Ranked::rank).containsExactly(1, 2, 2, 3);
    }

    @Test
    void averagesAreRoundedBeforeRankingSoNearlyEqualOnesTie() {
        List<SubjectRule> four = List.of(new SubjectRule(1, d("20"), d("1"), true),
                new SubjectRule(2, d("20"), d("1"), true), new SubjectRule(3, d("20"), d("1"), true),
                new SubjectRule(4, d("20"), d("1"), true));
        List<Figures> f = CALC.period(four, List.of(
                marks(10, 1L, "12.51", 2L, "12.50", 3L, "12.50", 4L, "12.50"),    // 50.01 ÷ 4 = 12.5025 → 12.50
                marks(11, 1L, "12.49", 2L, "12.50", 3L, "12.50", 4L, "12.50"),    // 49.99 ÷ 4 = 12.4975 → 12.50
                marks(12, 1L, "12.52", 2L, "12.51", 3L, "12.50", 4L, "12.50")));  // 50.03 ÷ 4 = 12.5075 → 12.51
        assertThat(f).extracting(Figures::average).containsExactly(d("12.50"), d("12.50"), d("12.51"));
        assertThat(CALC.rank(f, List.of())).extracting(Ranked::enrollmentId, Ranked::rank)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(12L, 1), org.assertj.core.groups.Tuple.tuple(10L, 2),
                        org.assertj.core.groups.Tuple.tuple(11L, 2));
    }

    @Test
    void semesterAndYearFormulas() {
        // monthly 12.00 and 13.00 → 12.50; (12.50 + 14.00) ÷ 2 = 13.25
        Figures s1 = CALC.semester(1, List.of(fig(1, "12.00"), fig(1, "13.00")), fig(1, "14.00"));
        assertThat(s1).isEqualTo(new Figures(1, d("13.25"), d("13.25"), d("13.25")));
        // (13.25 + 14.50) ÷ 2 = 13.875 → 13.88
        assertThat(CALC.year(1, s1, fig(1, "14.50")).average()).isEqualTo(d("13.88"));
        // monthly 12.33, 12.34, 12.34 → 37.01 ÷ 3 = 12.33666…; (12.33666… + 12.00) ÷ 2 = 12.16833… → 12.17
        assertThat(CALC.semester(1, List.of(fig(1, "12.33"), fig(1, "12.34"), fig(1, "12.34")), fig(1, "12.00"))
                .average()).isEqualTo(d("12.17"));
        // no monthly test: the exam alone; no exam: no semester; a missing semester: no year
        assertThat(CALC.semester(1, List.of(), fig(1, "11.11")).average()).isEqualTo(d("11.11"));
        assertThat(CALC.semester(1, List.of(fig(1, "12.00")), null)).isNull();
        assertThat(CALC.year(1, s1, null)).isNull();
        // weights from the settings: monthly ×1, exam ×2 → (12.50 + 2 × 14.00) ÷ 3 = 13.50
        ResultCalculator weighted = new ResultCalculator(Settings.parse("2", "true", "SKIP", "1, 2", "1,1"));
        assertThat(weighted.semester(1, List.of(fig(1, "12.00"), fig(1, "13.00")), fig(1, "14.00")).average())
                .isEqualTo(d("13.50"));
    }

    @Test
    void mentionBandEdges() {
        Band weak = new Band(1, d("0"), d("49.99"));
        Band fair = new Band(2, d("50"), d("64.99"));
        Band good = new Band(3, d("65"), d("100"));
        List<Band> bands = List.of(good, weak, fair);   // any order
        assertThat(ResultCalculator.mention(d("0"), bands)).isEqualTo(weak);
        assertThat(ResultCalculator.mention(d("49.99"), bands)).isEqualTo(weak);
        assertThat(ResultCalculator.mention(d("50.00"), bands)).isEqualTo(fair);
        assertThat(ResultCalculator.mention(d("64.99"), bands)).isEqualTo(fair);
        assertThat(ResultCalculator.mention(d("65.00"), bands)).isEqualTo(good);
        assertThat(ResultCalculator.mention(d("100.00"), bands)).isEqualTo(good);
        assertThat(ResultCalculator.mention(d("50"), List.of())).isNull();
        // rank() picks the mention from the percent
        assertThat(CALC.rank(List.of(new Figures(1, d("40"), d("40"), d("80.00"))), bands).getFirst().mention())
                .isEqualTo(good);
    }

    @Test
    void settingsAreReadFromText() {
        Settings s = Settings.parse(" 2 ", "false", "DENSE", "1,2", "3,1");
        assertThat(s.decimals()).isEqualTo(2);
        assertThat(s.absentAsZero()).isFalse();
        assertThat(s.ties()).isEqualTo(TieRule.DENSE);
        assertThat(s.semesterWeights()).isEqualTo(new Weights(d("1"), d("2")));
        // NT-01: settings compare by value, so two reads of the same text are equal
        assertThat(Settings.parse("2", "false", "DENSE", "1,2", "3,1")).isEqualTo(s).hasSameHashCodeAs(s);
        assertThat(Settings.parse(null, null, null, null, null).ties()).isEqualTo(TieRule.SKIP);
        assertThatThrownBy(() -> Settings.parse("2", "true", "SKIP", "1", "1,1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Settings.parse("2", "true", "SKIP", "0,0", "1,1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Settings.parse("2", "true", "SKIP", "-1,2", "1,1"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
