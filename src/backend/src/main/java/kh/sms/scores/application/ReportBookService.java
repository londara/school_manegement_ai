package kh.sms.scores.application;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import kh.sms.scores.application.ResultService.PeriodInfo;
import kh.sms.scores.application.ResultService.ResultType;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.redis.FastStore;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * 학생 성적 목록과 성적표 데이터 (공개 후 캐시).
 * A student's results for a year (API-RES-05) and the report book data of one result (API-RES-06). Staff with
 * {@code RESULT_VIEW} (or {@code SCORE_APPROVE}) of the school see every result; a parent of the student, or the
 * student, sees only <b>published</b> results — anything else answers 404, never 403 (BR-039, BR-051). The family
 * link is checked here as well as by the database rules (H2 has none).
 *
 * <p>A published report book is cached in Redis under the result's ID and publication time: a new calculation
 * makes new result rows and a new publication time, so a republished book never comes from the old entry (old
 * entries simply expire).
 */
// req: FR-RES-004, FR-PAR-002, BR-039, BR-051, API-RES-05, API-RES-06, NFR-PERF (cached reads), S5-T05
@Service
public class ReportBookService {

    static final Duration CACHE_TTL = Duration.ofDays(7);

    /**
     * Redis key prefix (+ student ID + {@code :PARENTS} or {@code :STUDENTS}, the reader's audience) of the family
     * home summary (FamilyService); dropped when a result is withdrawn.
     */
    public static final String FAMILY_SUMMARY_KEY = "family:summary:";

    /**
     * 학생 한 명의 가족 요약 캐시 키 (부모용·학생 본인용).
     * The family summary cache keys of one student: one per reader audience (review minor 8).
     *
     * @param studentId student
     * @return both keys
     */
    // req: S7-T03 (review minor 8)
    public static List<String> familySummaryKeys(long studentId) {
        return List.of(FAMILY_SUMMARY_KEY + studentId + ":PARENTS", FAMILY_SUMMARY_KEY + studentId + ":STUDENTS");
    }

    /**
     * 학생의 결과 1건 (목록).
     * One result of the student.
     *
     * @param resultId    result
     * @param resultType  type
     * @param periodId    period (PERIOD)
     * @param semesterId  semester (SEMESTER)
     * @param nameKh      period name, or {@code null} (semester / year: the screen names it)
     * @param nameEn      period name in English, or {@code null}
     * @param semester    semester number (SEMESTER)
     * @param classId     class
     * @param className   class name
     * @param average     average (points)
     * @param percent     average as a percent
     * @param rank        rank
     * @param classSize   students ranked
     * @param mentionKh   mention or {@code null}
     * @param mentionEn   mention (English) or {@code null}
     * @param passing     a pass ({@code null} without mention)
     * @param publishedAt when published, {@code null} when not (staff only)
     */
    public record ResultSummary(String resultId, ResultType resultType, String periodId, String semesterId,
            String nameKh, String nameEn, Integer semester, String classId, String className, BigDecimal average,
            BigDecimal percent, int rank, int classSize, String mentionKh, String mentionEn, Boolean passing,
            String publishedAt) {
    }

    /**
     * 성적표 열 (시험 기간).
     * A column of the report book: one test.
     *
     * @param periodId period
     * @param type     MONTHLY_TEST or SEMESTER_EXAM
     * @param nameKh   name
     * @param nameEn   name (English)
     */
    public record Column(String periodId, String type, String nameKh, String nameEn) {
    }

    /**
     * 한 과목의 점수 (열마다).
     * A subject's line: one mark per column.
     *
     * @param subjectId  subject
     * @param nameKh     name
     * @param nameEn     name (English)
     * @param maxScore   maximum
     * @param coefficient coefficient
     * @param counted    counted in the average
     * @param marks      one per column, same order
     */
    public record SubjectLine(String subjectId, String nameKh, String nameEn, BigDecimal maxScore,
            BigDecimal coefficient, boolean counted, List<Mark> marks) {
    }

    /**
     * 점수 1개.
     * One mark: a score, absent, or nothing entered ({@code score} null, {@code absent} false).
     *
     * @param score  score
     * @param absent absent from the test
     */
    public record Mark(BigDecimal score, boolean absent) {
    }

    /**
     * 기간 중 결석·지각.
     * Absences and late days in the result's dates.
     *
     * @param from         first day
     * @param to           last day
     * @param permission   absent with permission
     * @param noPermission absent without permission
     * @param late         late
     */
    public record Absences(String from, String to, int permission, int noPermission, int late) {
    }

    /**
     * 성적표 데이터.
     * Report book data of one result.
     *
     * @param resultId       result
     * @param resultType     type
     * @param periodId       period (PERIOD)
     * @param semesterId     semester (SEMESTER)
     * @param academicYearId year
     * @param academicYear   year name
     * @param schoolId       school
     * @param schoolNameKh   school name
     * @param schoolNameEn   school name (English)
     * @param classId        class
     * @param className      class name
     * @param gradeId        grade
     * @param homeroomTeacher homeroom teacher's name or {@code null}
     * @param studentId      student
     * @param studentCode    code
     * @param nameKh         Khmer name
     * @param nameLatin      Latin name
     * @param gender         M / F
     * @param dateOfBirth    date of birth
     * @param columns        tests of the result
     * @param subjects       curriculum subjects with their marks
     * @param total          Σ(score × coefficient)
     * @param average        average (points)
     * @param percent        average as a percent
     * @param rank           rank
     * @param classSize      students ranked
     * @param mentionKh      mention or {@code null}
     * @param mentionEn      mention (English) or {@code null}
     * @param letterGrade    letter or {@code null}
     * @param passing        a pass ({@code null} without mention)
     * @param absences       absences in the result's dates
     * @param teacherComment homeroom teacher's comment or {@code null}
     * @param calculatedAt   when calculated
     * @param publishedAt    when published, {@code null} when not (staff only)
     */
    public record ReportBook(String resultId, ResultType resultType, String periodId, String semesterId,
            String academicYearId, String academicYear, String schoolId, String schoolNameKh, String schoolNameEn,
            String classId, String className, int gradeId, String homeroomTeacher, String studentId,
            String studentCode, String nameKh, String nameLatin, String gender, String dateOfBirth,
            List<Column> columns, List<SubjectLine> subjects, BigDecimal total, BigDecimal average, BigDecimal percent,
            int rank, int classSize, String mentionKh, String mentionEn, String letterGrade, Boolean passing,
            Absences absences, String teacherComment, String calculatedAt, String publishedAt) {
    }

    /**
     * 찾은 결과 1건.
     * A found result row.
     *
     * @param id           result
     * @param enrollmentId enrollment
     * @param classId      class
     * @param schoolId     school
     * @param yearId       year
     * @param publishedAt  publication time or {@code null}
     */
    record Found(long id, long enrollmentId, long classId, long schoolId, long yearId, Timestamp publishedAt) {
    }

    /**
     * 접근이 확인된 결과.
     * A result the caller may see.
     *
     * @param found the result
     * @param staff the caller sees it as staff (else as family: then it is published)
     */
    record Allowed(Found found, boolean staff) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final ResultService results;
    private final FastStore store;
    private final JsonMapper json;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc    JDBC client
     * @param guard   access guard
     * @param results result service (periods of a result)
     * @param store   Redis (published report books)
     * @param json    JSON (cache entries)
     */
    public ReportBookService(JdbcClient jdbc, AccessGuard guard, ResultService results, FastStore store,
            JsonMapper json) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.results = results;
        this.store = store;
        this.json = json;
    }

    // ---------------------------------------------------------------------------------------------
    // API-RES-05
    // ---------------------------------------------------------------------------------------------

    /**
     * 학생의 학년도 결과 목록.
     * The student's results of a year: every result for staff of the school, only published ones for the family.
     *
     * @param studentId student
     * @param yearId    year
     * @return results: periods in test order, then semesters, then the year
     */
    // req: API-RES-05, BR-039
    @Transactional(readOnly = true)
    public List<ResultSummary> results(long studentId, long yearId) {
        return results(studentId, yearId, false);
    }

    /**
     * 가족 화면용 결과 목록 (공개된 것만, 직원이어도).
     * The student's published results for the family screens ({@code /me/...}): always the family view, even when
     * the parent is also staff of the school; 404 unless it is their own child (or themselves).
     *
     * @param studentId student
     * @param yearId    year
     * @return published results
     */
    // req: API-PAR-02, API-PAR-05, BR-039, BR-051
    @Transactional(readOnly = true)
    public List<ResultSummary> familyResults(long studentId, long yearId) {
        return results(studentId, yearId, true);
    }

    private List<ResultSummary> results(long studentId, long yearId, boolean familyOnly) {
        CurrentUser user = CurrentUsers.require();
        boolean staff = !familyOnly && staffSees(user, studentSchool(studentId));
        boolean family = !staff && familySees(user, studentId);
        if (!staff && !family) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
        Map<Long, Boolean> schools = new HashMap<>();
        // uq_student_results (year, enrollment, ...) per enrollment of the student (ix_enrollments_student)
        return jdbc.sql("""
                        select r.id, r.result_type, r.assessment_period_id, r.semester_id, p.name_kh, p.name_en, se.number,
                               r.class_id, c.name, r.average, r.average_percent, r.class_rank, r.class_size, m.mention_kh,
                               m.mention_en, m.is_passing, r.published_at, r.school_id
                        from student_results r
                        join classes c on c.id = r.class_id
                        left join assessment_periods p on p.id = r.assessment_period_id
                        left join semesters se on se.id = r.semester_id
                        left join mention_rules m on m.id = r.mention_rule_id
                        where r.academic_year_id = ? and r.enrollment_id in (select id from enrollments where student_id = ?)
                        order by case r.result_type when 'PERIOD' then 0 when 'SEMESTER' then 1 else 2 end,
                                 p.sort_order, p.id, se.number""")
                .param(yearId).param(studentId)
                .query((rs, n) -> {
                    Timestamp published = rs.getTimestamp(17);
                    if (family ? published == null
                            : !schools.computeIfAbsent(rs.getLong(18), id -> staffSees(user, id))) {
                        return null;   // H2 has no row-level security: the same rules here
                    }
                    return new ResultSummary(rs.getString(1), ResultType.valueOf(rs.getString(2)), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getString(6), (Integer) rs.getObject(7, Integer.class),
                            rs.getString(8), rs.getString(9), rs.getBigDecimal(10), rs.getBigDecimal(11), rs.getInt(12),
                            rs.getInt(13), rs.getString(14), rs.getString(15), (Boolean) rs.getObject(16, Boolean.class),
                            published == null || family ? null : published.toInstant().toString());
                })
                .list().stream().filter(r -> r != null).toList();
    }

    // ---------------------------------------------------------------------------------------------
    // API-RES-06
    // ---------------------------------------------------------------------------------------------

    /**
     * 성적표 데이터 (공개된 것은 캐시).
     * Report book data of one of the student's results; from Redis once published.
     *
     * @param studentId  student
     * @param yearId     year
     * @param type       result type
     * @param periodId   period (PERIOD)
     * @param semesterId semester (SEMESTER)
     * @return the report book
     */
    // req: API-RES-06, FR-RES-004, BR-039
    @Transactional(readOnly = true)
    public ReportBook reportBook(long studentId, long yearId, ResultType type, Long periodId, Long semesterId) {
        Long period = type == ResultType.PERIOD ? periodId : null;
        Long semester = type == ResultType.SEMESTER ? semesterId : null;
        Allowed allowed = allowed(studentId, yearId, type, period, semester);
        Found found = allowed.found();
        boolean staff = allowed.staff();
        if (found.publishedAt() == null) {
            return withoutPublication(build(found, type, period, semester), staff);
        }
        return withoutPublication(published(found, type, period, semester), staff);
    }

    /**
     * 공개된 성적표 (캐시).
     * A published report book, from Redis or built and kept there.
     *
     * @param found      published result
     * @param type       type
     * @param period     period (PERIOD)
     * @param semester   semester (SEMESTER)
     * @return the book
     */
    ReportBook published(Found found, ResultType type, Long period, Long semester) {
        String key = cacheKey(found);
        ReportBook cached = store.get(key).map(v -> json.readValue(v, ReportBook.class)).orElse(null);
        if (cached == null) {
            cached = build(found, type, period, semester);
            store.put(key, json.writeValueAsString(cached), CACHE_TTL);
        }
        return cached;
    }

    /**
     * 학생 결과 찾기 + 접근 확인 (성적표·PDF 공용).
     * Finds the student's result and checks the caller may see it: staff of the school, or the family when it is
     * published ({@code RESULT_NOT_PUBLISHED}); anything else {@code NOT_FOUND}.
     *
     * @param studentId student
     * @param yearId    year
     * @param type      type
     * @param period    period (PERIOD) or {@code null}
     * @param semester  semester (SEMESTER) or {@code null}
     * @return the result and how the caller sees it
     */
    Allowed allowed(long studentId, long yearId, ResultType type, Long period, Long semester) {
        return allowed(studentId, yearId, type, period, semester, false);
    }

    /**
     * 가족 화면용 성적표 (공개된 것만, 직원이어도).
     * Report book data for the family screens ({@code /me/...}, API-PAR-04): always the family view — own child
     * (or self) and published only — even when the parent is also staff of the school.
     *
     * @param studentId  student
     * @param yearId     year
     * @param type       result type
     * @param periodId   period (PERIOD)
     * @param semesterId semester (SEMESTER)
     * @return the published report book
     */
    // req: API-PAR-04, BR-039, BR-051
    @Transactional(readOnly = true)
    public ReportBook familyReportBook(long studentId, long yearId, ResultType type, Long periodId, Long semesterId) {
        Long period = type == ResultType.PERIOD ? periodId : null;
        Long semester = type == ResultType.SEMESTER ? semesterId : null;
        Found found = allowed(studentId, yearId, type, period, semester, true).found();
        return withoutPublication(published(found, type, period, semester), false);
    }

    /**
     * 본인 자녀(또는 본인)인지.
     * Whether the caller is a parent of the student or the student's own login.
     *
     * @param studentId student
     * @return {@code true} for the family
     */
    // req: BR-051
    public boolean isFamilyOf(long studentId) {
        return familySees(CurrentUsers.require(), studentId);
    }

    private Allowed allowed(long studentId, long yearId, ResultType type, Long period, Long semester,
            boolean familyOnly) {
        CurrentUser user = CurrentUsers.require();
        // the latest of the student's results of that kind (a class change during the year leaves two)
        List<Found> results = jdbc.sql("""
                        select id, enrollment_id, class_id, school_id, academic_year_id, published_at from student_results
                        where academic_year_id = ? and enrollment_id in (select id from enrollments where student_id = ?)
                          and result_type = ? and assessment_period_id is not distinct from ?
                          and semester_id is not distinct from ?
                        order by calculated_at desc, id desc""")
                .param(yearId).param(studentId).param(type.name()).param(period).param(semester)
                .query((rs, n) -> new Found(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5),
                        rs.getTimestamp(6)))
                .list();
        Found found = results.isEmpty() ? null : results.get(0);
        boolean staff = !familyOnly && found != null && staffSees(user, found.schoolId());
        if (!staff) {
            if (!familySees(user, studentId)) {
                throw new ApiException(ErrorCode.NOT_FOUND);
            }
            // MN-06: a family sees the latest *published* result; after a class change the new class's result
            // may not be published yet while the old class's is (the list shows that one, so opening it must work)
            found = results.stream().filter(r -> r.publishedAt() != null).findFirst()
                    .orElseThrow(() -> new ApiException(ErrorCode.RESULT_NOT_PUBLISHED));
        }
        return new Allowed(found, staff);
    }

    /**
     * 결과 ID 로 찾기 (작업용, 접근 확인 없음).
     * A result by ID, for jobs (they run in system scope after the request was checked).
     *
     * @param resultId result
     * @param yearId   year
     * @return the result
     */
    Found byId(long resultId, long yearId) {
        return jdbc.sql("""
                        select id, enrollment_id, class_id, school_id, academic_year_id, published_at from student_results
                        where academic_year_id = ? and id = ?""")
                .param(yearId).param(resultId)
                .query((rs, n) -> new Found(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5),
                        rs.getTimestamp(6)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    /**
     * 성적표 (작업용).
     * The report book for a job: published ones through the cache, unpublished ones (staff class PDFs) built.
     *
     * @param found    result
     * @param type     type
     * @param period   period (PERIOD)
     * @param semester semester (SEMESTER)
     * @return the book
     */
    ReportBook bookOf(Found found, ResultType type, Long period, Long semester) {
        return found.publishedAt() == null ? build(found, type, period, semester)
                : published(found, type, period, semester);
    }

    /** The key changes with every calculation (new result row) and publication (new time). */
    static String cacheKey(long resultId, Timestamp publishedAt) {
        return "reportbook:" + resultId + ":" + publishedAt.toInstant();
    }

    private static String cacheKey(Found found) {
        return cacheKey(found.id(), found.publishedAt());
    }

    /** Families do not need the publication time (only staff see unpublished books). */
    private static ReportBook withoutPublication(ReportBook b, boolean staff) {
        if (staff) {
            return b;
        }
        return new ReportBook(b.resultId(), b.resultType(), b.periodId(), b.semesterId(), b.academicYearId(),
                b.academicYear(), b.schoolId(), b.schoolNameKh(), b.schoolNameEn(), b.classId(), b.className(),
                b.gradeId(), b.homeroomTeacher(), b.studentId(), b.studentCode(), b.nameKh(), b.nameLatin(), b.gender(),
                b.dateOfBirth(), b.columns(), b.subjects(), b.total(), b.average(), b.percent(), b.rank(),
                b.classSize(), b.mentionKh(), b.mentionEn(), b.letterGrade(), b.passing(), b.absences(),
                b.teacherComment(), b.calculatedAt(), null);
    }

    private ReportBook build(Found f, ResultType type, Long period, Long semester) {
        List<PeriodInfo> periods = results.neededPeriods(f.yearId(), type, period, semester);
        Object[] head = jdbc.sql("""
                        select r.total_score, r.average, r.average_percent, r.class_rank, r.class_size, m.mention_kh,
                               m.mention_en, m.letter_grade, m.is_passing, r.teacher_comment, r.calculated_at,
                               r.published_at, y.name, y.start_date, y.end_date, sc.name_kh, sc.name_en, c.name,
                               c.grade_id, c.track_id, app_homeroom_name(c.id), s.id, s.student_code, s.name_kh, s.name_latin, s.gender,
                               s.date_of_birth
                        from student_results r
                        join academic_years y on y.id = r.academic_year_id
                        join schools sc on sc.id = r.school_id
                        join classes c on c.id = r.class_id
                        join enrollments e on e.id = r.enrollment_id
                        join students s on s.id = e.student_id
                        left join mention_rules m on m.id = r.mention_rule_id
                        where r.academic_year_id = ? and r.id = ?""")
                .param(f.yearId()).param(f.id())
                .query((rs, n) -> {
                    Object[] o = new Object[27];
                    for (int i = 0; i < o.length; i++) {
                        o[i] = rs.getObject(i + 1);
                    }
                    o[10] = rs.getTimestamp(11);
                    o[11] = rs.getTimestamp(12);
                    o[13] = rs.getDate(14).toLocalDate();
                    o[14] = rs.getDate(15).toLocalDate();
                    o[26] = rs.getDate(27) == null ? null : rs.getDate(27).toLocalDate();
                    return o;
                })
                .single();
        Integer track = head[19] == null ? null : ((Number) head[19]).intValue();
        int grade = ((Number) head[18]).intValue();

        // marks of the student in the result's tests: uq_scores_student (year, enrollment, period, subject)
        Map<String, Mark> marks = new HashMap<>();
        jdbc.sql("""
                        select subject_id, assessment_period_id, score, is_absent from scores
                        where academic_year_id = :year and enrollment_id = :enrollment and assessment_period_id in (:periods)""")
                .param("year", f.yearId()).param("enrollment", f.enrollmentId())
                .param("periods", periods.stream().map(PeriodInfo::id).toList())
                .query((rs, n) -> marks.put(rs.getLong(1) + ":" + rs.getLong(2),
                        new Mark(rs.getBigDecimal(3), rs.getBoolean(4))))
                .list();
        List<SubjectLine> subjects = jdbc.sql("""
                        select s.id, s.name_kh, s.name_en, cs.max_score, cs.coefficient, cs.is_counted_in_average
                        from curriculum_subjects cs join subjects s on s.id = cs.subject_id
                        where cs.academic_year_id = ? and cs.grade_id = ? and cs.track_id is not distinct from ?
                        order by cs.sort_order, s.code""")
                .param(f.yearId()).param(grade).param(track)
                .query((rs, n) -> {
                    long subject = rs.getLong(1);
                    List<Mark> line = new ArrayList<>();
                    for (PeriodInfo p : periods) {
                        line.add(marks.getOrDefault(subject + ":" + p.id(), new Mark(null, false)));
                    }
                    return new SubjectLine(String.valueOf(subject), rs.getString(2), rs.getString(3),
                            rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBoolean(6), line);
                })
                .list();

        LocalDate[] range = dates(type, periods, (LocalDate) head[13], (LocalDate) head[14]);
        int[] absent = new int[3];
        // ix_attendance_records_enrollment (enrollment, date)
        jdbc.sql("""
                        select status, count(*) from attendance_records
                        where academic_year_id = ? and enrollment_id = ? and attendance_date between ? and ?
                        group by status""")
                .param(f.yearId()).param(f.enrollmentId()).param(range[0]).param(range[1])
                .query((rs, n) -> {
                    int i = switch (rs.getString(1)) {
                        case "ABSENT_PERMISSION" -> 0;
                        case "ABSENT_NO_PERMISSION" -> 1;
                        default -> 2;
                    };
                    absent[i] = rs.getInt(2);
                    return i;
                })
                .list();

        Timestamp published = (Timestamp) head[11];
        return new ReportBook(String.valueOf(f.id()), type, period == null ? null : String.valueOf(period),
                semester == null ? null : String.valueOf(semester), String.valueOf(f.yearId()), (String) head[12],
                String.valueOf(f.schoolId()), (String) head[15], (String) head[16], String.valueOf(f.classId()),
                (String) head[17], grade, (String) head[20], String.valueOf(head[21]), (String) head[22],
                (String) head[23], (String) head[24], (String) head[25],
                head[26] == null ? null : head[26].toString(),
                periods.stream().map(p -> new Column(String.valueOf(p.id()), p.type(), p.nameKh(), p.nameEn())).toList(),
                subjects, (BigDecimal) head[0], (BigDecimal) head[1], (BigDecimal) head[2], ((Number) head[3]).intValue(),
                ((Number) head[4]).intValue(), (String) head[5], (String) head[6], (String) head[7], (Boolean) head[8],
                new Absences(range[0].toString(), range[1].toString(), absent[0], absent[1], absent[2]),
                (String) head[9], ((Timestamp) head[10]).toInstant().toString(),
                published == null ? null : published.toInstant().toString());
    }

    /**
     * The dates whose absences the book shows: a monthly test its month, an exam its semester, a semester result
     * its semester, the year result the year.
     */
    private LocalDate[] dates(ResultType type, List<PeriodInfo> periods, LocalDate yearStart, LocalDate yearEnd) {
        if (type == ResultType.YEAR) {
            return new LocalDate[] {yearStart, yearEnd};
        }
        long semesterId = periods.getFirst().semesterId();
        LocalDate[] semester = jdbc.sql("select start_date, end_date from semesters where id = ?").param(semesterId)
                .query((rs, n) -> new LocalDate[] {rs.getDate(1).toLocalDate(), rs.getDate(2).toLocalDate()}).single();
        PeriodInfo p = periods.getFirst();
        if (type == ResultType.PERIOD && "MONTHLY_TEST".equals(p.type())) {
            LocalDate first = p.end().withDayOfMonth(1);
            return new LocalDate[] {first.isBefore(semester[0]) ? semester[0] : first, p.end()};
        }
        return semester;
    }

    // ---------------------------------------------------------------------------------------------
    // Access
    // ---------------------------------------------------------------------------------------------

    private long studentSchool(long studentId) {
        return jdbc.sql("select school_id from students where id = ?").param(studentId).query(Long.class).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    /** RESULT_VIEW or SCORE_APPROVE with the school inside the scope. */
    boolean staffSees(CurrentUser user, long schoolId) {
        for (String permission : List.of(ResultService.VIEW, ResultService.APPROVE)) {
            if (user.has(permission)) {
                try {
                    guard.requireSchool(permission, schoolId);
                    return true;
                } catch (ApiException e) {
                    // outside this permission's scope: try the next one
                }
            }
        }
        return false;
    }

    /** A parent linked to the student as guardian, or the student's own login (BR-051). */
    private boolean familySees(CurrentUser user, long studentId) {
        if (!user.hasRole("PARENT") && !user.hasRole("STUDENT")) {
            return false;
        }
        // guardians.user_id and students.user_id are unique (indexed); student_guardians' key starts with student_id
        return jdbc.sql("""
                        select count(*) from students s
                        where s.id = ?
                          and (s.user_id = ?
                               or exists (select 1 from student_guardians sg join guardians g on g.id = sg.guardian_id
                                          where sg.student_id = s.id and g.user_id = ?))""")
                .param(studentId).param(user.userId()).param(user.userId()).query(Long.class).single() > 0;
    }
}
