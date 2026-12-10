package kh.sms.family.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import kh.sms.communication.application.AnnouncementService;
import kh.sms.scores.application.ReportBookService;
import kh.sms.scores.application.ReportBookService.ReportBook;
import kh.sms.scores.application.ReportBookService.ResultSummary;
import kh.sms.scores.application.ResultService.ResultType;
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.redis.FastStore;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * 보호자·학생 화면 데이터.
 * Data for the parent and student screens: my children, a one-screen summary (this month's absences, the latest
 * published result), attendance by month, the published report book, and the student's own home. Every call
 * checks the family link (also on H2, which has no row-level security); anything not the caller's own child (or
 * self) answers 404. The summary is cached for a minute per student (both parents read the same).
 */
// req: FR-PAR-002, FR-PAR-003, BR-039, BR-051, API-PAR-01..05, S5-T07
@Service
public class FamilyService {

    static final Duration SUMMARY_TTL = Duration.ofSeconds(60);

    /**
     * 현재 학급.
     * Where the child is now (the active enrollment, else the latest).
     *
     * @param enrollmentId   enrollment
     * @param classId        class
     * @param className      class name
     * @param gradeId        grade
     * @param schoolId       school
     * @param schoolNameKh   school name
     * @param schoolNameEn   school name (English)
     * @param academicYearId year
     * @param status         enrollment status
     */
    public record Placement(String enrollmentId, String classId, String className, int gradeId, String schoolId,
            String schoolNameKh, String schoolNameEn, String academicYearId, String status) {
    }

    /**
     * 자녀 1명.
     * One child.
     *
     * @param studentId   student
     * @param studentCode code
     * @param nameKh      Khmer name
     * @param nameLatin   Latin name
     * @param gender      M / F
     * @param placement   current class, or {@code null} when never enrolled
     */
    public record Child(String studentId, String studentCode, String nameKh, String nameLatin, String gender,
            Placement placement) {
    }

    /**
     * 월간 결석 수.
     * Absences and late days of a month.
     *
     * @param permission   absent with permission
     * @param noPermission absent without permission
     * @param late         late
     */
    public record Counts(int permission, int noPermission, int late) {
    }

    /**
     * 최근 공개 결과.
     * The latest published result.
     *
     * @param resultId    result
     * @param resultType  type
     * @param periodId    period (PERIOD)
     * @param semesterId  semester (SEMESTER)
     * @param nameKh      period name or {@code null}
     * @param nameEn      period name (English) or {@code null}
     * @param semester    semester number (SEMESTER)
     * @param average     average
     * @param percent     percent
     * @param rank        rank
     * @param classSize   students ranked
     * @param mentionKh   mention
     * @param mentionEn   mention (English)
     * @param passing     a pass
     * @param publishedAt when published
     */
    public record Latest(String resultId, ResultType resultType, String periodId, String semesterId, String nameKh,
            String nameEn, Integer semester, BigDecimal average, BigDecimal percent, int rank, int classSize,
            String mentionKh, String mentionEn, Boolean passing, String publishedAt) {
    }

    /**
     * 한 화면 요약.
     * The one-screen summary.
     *
     * @param child         the child
     * @param month         this month (yyyy-MM)
     * @param absences      this month's absences
     * @param latestResult  latest published result or {@code null}
     * @param announcements the latest announcements of the child's school and class (id, title, body, createdAt)
     */
    public record Summary(Child child, String month, Counts absences, Latest latestResult,
            List<Map<String, Object>> announcements) {
    }

    /**
     * 출결 1일.
     * One day with a record (no record = present).
     *
     * @param date   date
     * @param status LATE, ABSENT_PERMISSION or ABSENT_NO_PERMISSION
     * @param note   teacher's note or {@code null}
     */
    public record Day(String date, String status, String note) {
    }

    /**
     * 월간 출결.
     * Attendance of a month.
     *
     * @param month  yyyy-MM
     * @param days   days with a record, by date
     * @param totals totals
     */
    public record Month(String month, List<Day> days, Counts totals) {
    }

    /**
     * 학생 본인 화면.
     * The student's own home.
     *
     * @param summary summary
     * @param results published results of the current year
     */
    public record StudentHome(Summary summary, List<ResultSummary> results) {
    }

    private final JdbcClient jdbc;
    private final ReportBookService books;
    private final FastStore store;
    private final JsonMapper json;
    private final Clock clock;
    private final AnnouncementService announcements;
    /** Announcements on the parent home (API-PAR-02). */
    static final int SUMMARY_ANNOUNCEMENTS = 3;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc  JDBC client
     * @param books report books and the family link check
     * @param store Redis (summary)
     * @param json  JSON (cache entries)
     * @param clock clock (this month in school time)
     * @param announcements announcements of the child's school and class (summary)
     */
    public FamilyService(JdbcClient jdbc, ReportBookService books, FastStore store, JsonMapper json, Clock clock,
            AnnouncementService announcements) {
        this.announcements = announcements;
        this.jdbc = jdbc;
        this.books = books;
        this.store = store;
        this.json = json;
        this.clock = clock;
    }

    /**
     * 내 자녀 목록.
     * The caller's children (parents only).
     *
     * @return children, oldest first
     */
    // req: API-PAR-01
    @Transactional(readOnly = true)
    public List<Child> children() {
        CurrentUser user = CurrentUsers.require();
        if (!user.hasRole("PARENT")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        // guardians.user_id is unique; ix_student_guardians_guardian
        List<Object[]> rows = jdbc.sql("""
                        select s.id, s.student_code, s.name_kh, s.name_latin, s.gender
                        from guardians g
                        join student_guardians sg on sg.guardian_id = g.id
                        join students s on s.id = sg.student_id
                        where g.user_id = ?
                        order by s.date_of_birth, s.id""")
                .param(user.userId())
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5)})
                .list();
        Map<Long, Placement> placed = placements(rows.stream().map(r -> (Long) r[0]).toList());
        return rows.stream().map(r -> new Child(String.valueOf(r[0]), (String) r[1], (String) r[2], (String) r[3],
                (String) r[4], placed.get((Long) r[0]))).toList();
    }

    /**
     * 자녀 요약 (1분 캐시).
     * One-screen summary of the caller's child (or of the student themselves).
     *
     * @param studentId student
     * @return the summary
     */
    // req: API-PAR-02
    @Transactional(readOnly = true)
    public Summary summary(long studentId) {
        requireFamily(studentId);
        // review minor 8: a student reading their own home sees the students' announcements, a parent the parents'
        Long studentUser = jdbc.sql("select user_id from students where id = ?").param(studentId).query(Long.class)
                .optional().orElse(null);
        String audience = studentUser != null && studentUser == CurrentUsers.require().userId() ? "STUDENTS" : "PARENTS";
        String key = ReportBookService.FAMILY_SUMMARY_KEY + studentId + ":" + audience;
        Summary cached = store.get(key).map(v -> json.readValue(v, Summary.class)).orElse(null);
        if (cached != null) {
            return cached;
        }
        Child child = child(studentId);
        LocalDate today = SchoolTime.today(clock);
        YearMonth month = YearMonth.from(today);
        Counts absences = counts(days(studentId, month.atDay(1), today));
        Latest latest = child.placement() == null ? null : latest(studentId,
                Long.parseLong(child.placement().academicYearId()));
        // S6-T08: the latest announcements of the child's school and class (and its district, province, country)
        List<Map<String, Object>> news = child.placement() == null ? List.of()
                : announcements.forChild(Long.parseLong(child.placement().schoolId()),
                        Long.parseLong(child.placement().classId()), audience, SUMMARY_ANNOUNCEMENTS).stream()
                        .map(a -> Map.<String, Object>of("id", a.id(), "title", a.title(), "body", a.body(),
                                "createdAt", a.createdAt()))
                        .toList();
        Summary summary = new Summary(child, month.toString(), absences, latest, news);
        store.put(key, json.writeValueAsString(summary), SUMMARY_TTL);
        return summary;
    }

    /**
     * 월간 출결.
     * Attendance of the child for a month (default: this month).
     *
     * @param studentId student
     * @param month     yyyy-MM or {@code null}
     * @return the month
     */
    // req: API-PAR-03
    @Transactional(readOnly = true)
    public Month attendance(long studentId, String month) {
        requireFamily(studentId);
        YearMonth ym;
        try {
            ym = month == null || month.isBlank() ? YearMonth.from(SchoolTime.today(clock)) : YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                    List.of(FieldViolation.of("month", FieldErrorCode.INVALID_FORMAT)), Map.of());
        }
        List<Day> days = days(studentId, ym.atDay(1), ym.atEndOfMonth());
        return new Month(ym.toString(), days, counts(days));
    }

    /**
     * 공개된 결과 목록.
     * The child's published results of a year (default: the year of the child's current class), newest first —
     * the report book list of the parent and student screens.
     *
     * @param studentId student
     * @param yearId    year or {@code null}
     * @return published results
     */
    // req: API-PAR-04, FR-PAR-002, S5-T10
    @Transactional(readOnly = true)
    public List<ResultSummary> results(long studentId, Long yearId) {
        requireFamily(studentId);
        Long year = yearId;
        if (year == null) {
            Placement placed = placements(List.of(studentId)).get(studentId);
            if (placed == null) {
                return List.of();
            }
            year = Long.parseLong(placed.academicYearId());
        }
        return books.familyResults(studentId, year);
    }

    /**
     * 공개된 성적표.
     * The child's published report book (same data as API-RES-06).
     *
     * @param studentId  student
     * @param yearId     year
     * @param type       type
     * @param periodId   period (PERIOD)
     * @param semesterId semester (SEMESTER)
     * @return the report book
     */
    // req: API-PAR-04
    public ReportBook reportBook(long studentId, long yearId, ResultType type, Long periodId, Long semesterId) {
        return books.familyReportBook(studentId, yearId, type, periodId, semesterId);
    }

    /**
     * 학생 본인 화면.
     * The student's own home: the summary and this year's published results.
     *
     * @return the home
     */
    // req: API-PAR-05, FR-PAR-003
    @Transactional(readOnly = true)
    public StudentHome student() {
        CurrentUser user = CurrentUsers.require();
        if (!user.hasRole("STUDENT")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        long studentId = jdbc.sql("select id from students where user_id = ?").param(user.userId()).query(Long.class)
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        Summary summary = summary(studentId);
        List<ResultSummary> results = summary.child().placement() == null ? List.of()
                : books.familyResults(studentId, Long.parseLong(summary.child().placement().academicYearId()));
        return new StudentHome(summary, results);
    }

    // ------------------------------------------------------------------------------------------------

    private void requireFamily(long studentId) {
        if (!books.isFamilyOf(studentId)) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
    }

    private Child child(long studentId) {
        Object[] s = jdbc.sql("select student_code, name_kh, name_latin, gender from students where id = ?")
                .param(studentId)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)})
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        return new Child(String.valueOf(studentId), (String) s[0], (String) s[1], (String) s[2], (String) s[3],
                placements(List.of(studentId)).get(studentId));
    }

    /**
     * The enrollment of each student in the current school year (active first), else the active one, else the
     * latest (ix_enrollments_student). After year-end promotion the old enrollment is COMPLETED and a new ACTIVE one
     * exists in next year: the family keeps seeing this year's class and results until next year becomes current.
     */
    private Map<Long, Placement> placements(List<Long> studentIds) {
        Map<Long, Placement> out = new HashMap<>();
        if (studentIds.isEmpty()) {
            return out;
        }
        jdbc.sql("""
                        select e.student_id, e.id, c.id, c.name, c.grade_id, sc.id, sc.name_kh, sc.name_en,
                               c.academic_year_id, e.status
                        from enrollments e
                        join classes c on c.id = e.class_id
                        join schools sc on sc.id = e.school_id
                        join academic_years y on y.id = c.academic_year_id
                        where e.student_id in (:ids)
                        order by e.student_id, case when y.is_current then 0 else 1 end,
                                 case when e.status = 'ACTIVE' then 0 else 1 end, e.enrolled_on desc,
                                 e.id desc""")
                .param("ids", studentIds)
                .query((rs, n) -> out.putIfAbsent(rs.getLong(1), new Placement(rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getInt(5), rs.getString(6), rs.getString(7), rs.getString(8),
                        rs.getString(9), rs.getString(10))))
                .list();
        return out;
    }

    /** Days with a record (ix_attendance_records_enrollment: enrollment, date). */
    private List<Day> days(long studentId, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                        select attendance_date, status, note from attendance_records
                        where enrollment_id in (select id from enrollments where student_id = ?)
                          and attendance_date between ? and ?
                        order by attendance_date""")
                .param(studentId).param(from).param(to)
                .query((rs, n) -> new Day(rs.getDate(1).toLocalDate().toString(), rs.getString(2), rs.getString(3)))
                .list();
    }

    private static Counts counts(List<Day> days) {
        int[] c = new int[3];
        for (Day d : days) {
            switch (d.status()) {
                case "ABSENT_PERMISSION" -> c[0]++;
                case "ABSENT_NO_PERMISSION" -> c[1]++;
                default -> c[2]++;
            }
        }
        return new Counts(c[0], c[1], c[2]);
    }

    /** The latest published result of the year (uq_student_results: year, enrollment, ...). */
    private Latest latest(long studentId, long yearId) {
        List<Latest> found = jdbc.sql("""
                        select r.id, r.result_type, r.assessment_period_id, r.semester_id, p.name_kh, p.name_en, se.number,
                               r.average, r.average_percent, r.class_rank, r.class_size, m.mention_kh, m.mention_en,
                               m.is_passing, r.published_at
                        from student_results r
                        left join assessment_periods p on p.id = r.assessment_period_id
                        left join semesters se on se.id = r.semester_id
                        left join mention_rules m on m.id = r.mention_rule_id
                        where r.academic_year_id = ? and r.enrollment_id in (select id from enrollments where student_id = ?)
                          and r.published_at is not null
                        order by r.published_at desc, r.id desc
                        limit 1""")
                .param(yearId).param(studentId)
                .query((rs, n) -> new Latest(rs.getString(1), ResultType.valueOf(rs.getString(2)), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), (Integer) rs.getObject(7, Integer.class),
                        rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getInt(10), rs.getInt(11), rs.getString(12),
                        rs.getString(13), (Boolean) rs.getObject(14, Boolean.class),
                        rs.getTimestamp(15).toInstant().toString()))
                .list();
        return found.isEmpty() ? null : found.getFirst();
    }
}
