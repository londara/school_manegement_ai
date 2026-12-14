package kh.sms.scores.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 성적 계산 (DB 없음, BigDecimal, 반올림 명시).
 * Result arithmetic without the database: period averages, semester and year averages, ranks and mentions.
 * {@code BigDecimal} only, never {@code double}; every rounding is {@link RoundingMode#HALF_UP} to the configured
 * number of decimals, and averages are rounded <b>before</b> ranking so equal rounded averages tie. The known-answer
 * tests aim at this class (S4-T05, S4-T10).
 *
 * <ul>
 *   <li>Period: average = Σ(score × coefficient) ÷ Σ(coefficient); percent = Σ(score × coefficient) ÷
 *       Σ(max × coefficient) × 100 — subjects counted in the average only. Absent counts as 0 when the setting
 *       says so (PM 2026-12-08); otherwise the subject is left out for that student.</li>
 *   <li>Semester: (average of the semester's monthly tests × w1 + exam × w2) ÷ (w1 + w2) (BR-035).</li>
 *   <li>Year: (semester 1 × w1 + semester 2 × w2) ÷ (w1 + w2) (BR-035).</li>
 *   <li>Rank: by the rounded average, high to low; {@code SKIP} ties 1, 2, 2, 4 (BR-036, AMB-003) or
 *       {@code DENSE} 1, 2, 2, 3. Class size = the number ranked.</li>
 * </ul>
 */
// req: FR-RES-001, BR-035..037, AMB-003, PM 2026-12-08, S4-T05
public final class ResultCalculator {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    /** Intermediate divisions keep this many decimals before the final rounding. */
    private static final int WORK_SCALE = 10;

    /**
     * 동점 석차 방식 (SKIP 1, 2, 2, 4 / DENSE 1, 2, 2, 3).
     * How equal averages are ranked.
     */
    public enum TieRule {
        /** 1, 2, 2, 4 (BR-036). */
        SKIP,
        /** 1, 2, 2, 3. */
        DENSE
    }

    /**
     * 계산 설정 (system_settings).
     * Calculation settings.
     *
     * @param decimals       decimals of averages, percents and totals
     * @param absentAsZero   absent counts as 0 (otherwise the subject is left out for that student)
     * @param ties           tie rule
     * @param semesterWeights monthly-average weight and exam weight
     * @param yearWeights    semester 1 weight and semester 2 weight
     */
    public record Settings(int decimals, boolean absentAsZero, TieRule ties, Weights semesterWeights,
            Weights yearWeights) {

        /**
         * 기본 설정: 소수 2자리, 결시 = 0, 동점 SKIP, 같은 가중치.
         * PM decisions 2026-12-08: 2 decimals, absent = 0, ties skip, equal weights.
         *
         * @return the default settings
         */
        public static Settings defaults() {
            return new Settings(2, true, TieRule.SKIP, Weights.EQUAL, Weights.EQUAL);
        }

        /**
         * 설정 값 해석 ({@code "1,1"} 형식 가중치).
         * Reads the settings from their stored text.
         *
         * @param decimals        e.g. "2"
         * @param absentAsZero    "true" / "false"
         * @param ties            SKIP / DENSE
         * @param semesterWeights e.g. "1,1"
         * @param yearWeights     e.g. "1,1"
         * @return the settings
         */
        public static Settings parse(String decimals, String absentAsZero, String ties, String semesterWeights,
                String yearWeights) {
            Settings d = defaults();
            return new Settings(decimals == null ? d.decimals() : Integer.parseInt(decimals.strip()),
                    absentAsZero == null ? d.absentAsZero() : Boolean.parseBoolean(absentAsZero.strip()),
                    ties == null ? d.ties() : TieRule.valueOf(ties.strip()),
                    semesterWeights == null ? d.semesterWeights() : weights(semesterWeights),
                    yearWeights == null ? d.yearWeights() : weights(yearWeights));
        }

        private static Weights weights(String text) {
            String[] parts = text.split(",");
            if (parts.length != 2) {
                throw new IllegalArgumentException("weights must look like 1,1: " + text);
            }
            try {
                return new Weights(new BigDecimal(parts[0].strip()), new BigDecimal(parts[1].strip()));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(e.getMessage() + ": " + text, e);
            }
        }
    }

    /**
     * 두 값의 가중치 (불변).
     * Weights of two parts: monthly average and exam, or semester 1 and semester 2. A record of two values, not an
     * array, so settings stay immutable and compare by value (review NT-01).
     *
     * @param first  weight of the first part (&gt;= 0)
     * @param second weight of the second part (&gt;= 0)
     */
    // req: NT-01, BR-035
    public record Weights(BigDecimal first, BigDecimal second) {

        /** Equal weights (1, 1). */
        public static final Weights EQUAL = new Weights(BigDecimal.ONE, BigDecimal.ONE);

        /**
         * 검증: 둘 다 0 이상이고 합이 양수.
         * Checks both are &gt;= 0 with a positive sum.
         *
         * @param first  weight of the first part
         * @param second weight of the second part
         */
        public Weights {
            if (first.signum() < 0 || second.signum() < 0 || first.add(second).signum() <= 0) {
                throw new IllegalArgumentException("weights must be >= 0 with a positive sum");
            }
        }
    }

    /**
     * 교육과정 과목 1개.
     * One curriculum subject.
     *
     * @param subjectId   subject
     * @param max         max score
     * @param coefficient coefficient (&gt; 0)
     * @param counted     counted in the average
     */
    public record SubjectRule(long subjectId, BigDecimal max, BigDecimal coefficient, boolean counted) {
    }

    /**
     * 학생 1명의 과목 점수 (결시 = null 점수 + absent).
     * One student's marks in a test.
     *
     * @param enrollmentId enrollment
     * @param scores       subject → score; a subject missing from both maps has no score yet
     * @param absent       subjects the student was absent from
     */
    public record StudentMarks(long enrollmentId, Map<Long, BigDecimal> scores, java.util.Set<Long> absent) {
    }

    /**
     * 학생 1명의 계산 결과 (순위 전).
     * One student's figures before ranking.
     *
     * @param enrollmentId enrollment
     * @param total        Σ(score × coefficient), rounded
     * @param average      average in points, rounded
     * @param percent      average as a percent of the maximum, rounded
     */
    public record Figures(long enrollmentId, BigDecimal total, BigDecimal average, BigDecimal percent) {
    }

    /**
     * 순위가 매겨진 결과.
     * A ranked result.
     *
     * @param enrollmentId enrollment
     * @param total        total
     * @param average      average
     * @param percent      percent
     * @param rank         rank (1 = best)
     * @param classSize    number of students ranked
     * @param mention      mention band, or {@code null} when no band covers the percent
     */
    public record Ranked(long enrollmentId, BigDecimal total, BigDecimal average, BigDecimal percent, int rank,
            int classSize, Band mention) {
    }

    /**
     * 평어 구간.
     * A mention band.
     *
     * @param id         mention rule ID
     * @param minPercent lowest percent of the band
     * @param maxPercent highest percent of the band
     */
    public record Band(long id, BigDecimal minPercent, BigDecimal maxPercent) {
    }

    /**
     * 일부 학생의 점수가 빠짐: 계산하지 않는다.
     * Scores missing for some students: the calculation refuses to guess.
     */
    public static final class IncompleteScoresException extends RuntimeException {

        private static final long serialVersionUID = 1L;
        private final transient List<Long> subjectIds;

        /**
         * 점수가 빠진 과목으로 예외를 만든다.
         * Creates the exception for the subjects with a missing score.
         *
         * @param subjectIds subjects with a missing score
         */
        public IncompleteScoresException(List<Long> subjectIds) {
            super("scores missing for subjects " + subjectIds);
            this.subjectIds = List.copyOf(subjectIds);
        }

        /**
         * 점수가 빠진 과목 ID.
         * The subjects with a missing score.
         *
         * @return subjects with a missing score
         */
        public List<Long> subjectIds() {
            return subjectIds;
        }
    }

    private final Settings settings;

    /**
     * 계산 설정으로 계산기를 만든다.
     * Creates the calculator with its settings.
     *
     * @param settings calculation settings
     */
    public ResultCalculator(Settings settings) {
        this.settings = Objects.requireNonNull(settings);
    }

    /**
     * 시험 1개의 학생별 결과 (모든 학생의 모든 과목 점수 필요).
     * Figures of one test for every student. Every student needs a score or an absent mark in every counted
     * subject.
     *
     * @param subjects curriculum of the class
     * @param students students' marks
     * @return figures per student, in input order
     * @throws IncompleteScoresException when a counted subject has no score or absent mark for a student
     */
    public List<Figures> period(List<SubjectRule> subjects, List<StudentMarks> students) {
        List<SubjectRule> counted = subjects.stream().filter(SubjectRule::counted).toList();
        List<Long> missing = new ArrayList<>();
        for (SubjectRule s : counted) {
            for (StudentMarks m : students) {
                if (!m.scores().containsKey(s.subjectId()) && !m.absent().contains(s.subjectId())) {
                    missing.add(s.subjectId());
                    break;
                }
            }
        }
        if (!missing.isEmpty()) {
            throw new IncompleteScoresException(missing);
        }
        List<Figures> out = new ArrayList<>(students.size());
        for (StudentMarks m : students) {
            BigDecimal total = BigDecimal.ZERO;
            BigDecimal coefficients = BigDecimal.ZERO;
            BigDecimal maximum = BigDecimal.ZERO;
            for (SubjectRule s : counted) {
                BigDecimal score = m.scores().get(s.subjectId());
                if (score == null && !settings.absentAsZero()) {
                    continue;   // absent and not counted as 0: the subject is left out for this student
                }
                BigDecimal value = score == null ? BigDecimal.ZERO : score;
                total = total.add(value.multiply(s.coefficient()));
                coefficients = coefficients.add(s.coefficient());
                maximum = maximum.add(s.max().multiply(s.coefficient()));
            }
            if (coefficients.signum() == 0) {
                out.add(new Figures(m.enrollmentId(), round(BigDecimal.ZERO), round(BigDecimal.ZERO),
                        round(BigDecimal.ZERO)));
                continue;
            }
            out.add(new Figures(m.enrollmentId(), round(total),
                    round(total.divide(coefficients, WORK_SCALE, RoundingMode.HALF_UP)),
                    round(total.multiply(HUNDRED).divide(maximum, WORK_SCALE, RoundingMode.HALF_UP))));
        }
        return out;
    }

    /**
     * 학기 결과: (월례 시험 평균 × w1 + 학기 시험 × w2) ÷ (w1 + w2).
     * Semester figures of one student from the (rounded) figures of the semester's monthly tests and its exam.
     * Without monthly tests the exam alone counts; without the exam there is no semester result.
     *
     * @param enrollmentId enrollment
     * @param monthly      monthly test figures (may be empty)
     * @param exam         exam figures, or {@code null}
     * @return the semester figures, or {@code null} without an exam
     */
    public Figures semester(long enrollmentId, List<Figures> monthly, Figures exam) {
        if (exam == null) {
            return null;
        }
        if (monthly.isEmpty()) {
            return new Figures(enrollmentId, exam.total(), exam.average(), exam.percent());
        }
        BigDecimal n = BigDecimal.valueOf(monthly.size());
        Weights w = settings.semesterWeights();
        return combine(enrollmentId,
                new Figures(enrollmentId,
                        sum(monthly, Figures::total).divide(n, WORK_SCALE, RoundingMode.HALF_UP),
                        sum(monthly, Figures::average).divide(n, WORK_SCALE, RoundingMode.HALF_UP),
                        sum(monthly, Figures::percent).divide(n, WORK_SCALE, RoundingMode.HALF_UP)),
                exam, w.first(), w.second());
    }

    /**
     * 학년 결과: (1학기 × w1 + 2학기 × w2) ÷ (w1 + w2).
     * Year figures of one student from the two semesters; both are needed.
     *
     * @param enrollmentId enrollment
     * @param first        semester 1, or {@code null}
     * @param second       semester 2, or {@code null}
     * @return the year figures, or {@code null} when a semester is missing
     */
    public Figures year(long enrollmentId, Figures first, Figures second) {
        if (first == null || second == null) {
            return null;
        }
        Weights w = settings.yearWeights();
        return combine(enrollmentId, first, second, w.first(), w.second());
    }

    /**
     * 순위와 평어 (반올림된 평균 기준).
     * Ranks the figures by their (already rounded) average and picks each mention.
     *
     * @param figures figures of the students to rank
     * @param bands   mention bands of the level (any order)
     * @return ranked results, best first (ties in input order)
     */
    public List<Ranked> rank(List<Figures> figures, List<Band> bands) {
        List<Figures> sorted = new ArrayList<>(figures);
        sorted.sort(Comparator.comparing(Figures::average).reversed());
        List<Ranked> out = new ArrayList<>(sorted.size());
        Map<BigDecimal, Integer> rankOf = new HashMap<>();
        int distinct = 0;
        for (int i = 0; i < sorted.size(); i++) {
            Figures f = sorted.get(i);
            BigDecimal key = f.average().stripTrailingZeros();
            Integer rank = rankOf.get(key);
            if (rank == null) {
                distinct++;
                rank = settings.ties() == TieRule.SKIP ? i + 1 : distinct;
                rankOf.put(key, rank);
            }
            out.add(new Ranked(f.enrollmentId(), f.total(), f.average(), f.percent(), rank, sorted.size(),
                    mention(f.percent(), bands)));
        }
        return out;
    }

    /**
     * 백분율의 평어 구간 (최저값이 가장 큰 해당 구간).
     * The band whose lowest percent is the highest one not above the percent; {@code null} when none.
     *
     * @param percent percent
     * @param bands   bands
     * @return the band or {@code null}
     */
    public static Band mention(BigDecimal percent, List<Band> bands) {
        // bands cover 0..100 without gaps (BR-037, checked when saved), so the lowest bound decides
        Band best = null;
        for (Band b : bands) {
            if (b.minPercent().compareTo(percent) <= 0
                    && (best == null || b.minPercent().compareTo(best.minPercent()) > 0)) {
                best = b;
            }
        }
        return best;
    }

    private Figures combine(long enrollmentId, Figures a, Figures b, BigDecimal wa, BigDecimal wb) {
        BigDecimal w = wa.add(wb);
        return new Figures(enrollmentId,
                round(weighted(a.total(), b.total(), wa, wb, w)),
                round(weighted(a.average(), b.average(), wa, wb, w)),
                round(weighted(a.percent(), b.percent(), wa, wb, w)));
    }

    private static BigDecimal weighted(BigDecimal a, BigDecimal b, BigDecimal wa, BigDecimal wb, BigDecimal w) {
        return a.multiply(wa).add(b.multiply(wb)).divide(w, WORK_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal sum(List<Figures> list, java.util.function.Function<Figures, BigDecimal> f) {
        return list.stream().map(f).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal round(BigDecimal value) {
        return value.setScale(settings.decimals(), RoundingMode.HALF_UP);
    }
}
