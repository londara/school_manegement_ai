package kh.sms.attendance.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import kh.sms.academic.application.SchoolDaysService;
import kh.sms.academic.application.SchoolDaysService.SchoolCalendar;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.communication.application.AbsenceAlertJob;
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 출결: 학급별 하루 1회, 결석·지각 학생만 저장, 교사는 담당 학급·3일 이내, 교장은 학년도 전체.
 * Attendance: once per class per day; only late / absent students are stored (no row = present). Teachers take
 * attendance for classes they teach or are homeroom of, for today and up to 3 days back; the director for any
 * date of the year. Dates must be school days inside the class's academic year and not in the future; a student
 * counts only on dates they were enrolled in the class. Corrections of saved attendance are audited (the first
 * entry is not). Never cached (NFR-SCALE-05).
 */
// req: FR-ATT-001..006, BR-020..026, AMB-001, API-ATT-01..05, S3-T06, S3-T07
@Service
public class AttendanceService {

    static final String TAKE = "ATTENDANCE_TAKE";
    static final String VIEW = "ATTENDANCE_VIEW";
    /** BR-025 / AMB-001: teachers may enter or correct today and up to 3 days back. */
    static final int TEACHER_DAYS_BACK = 3;
    static final Set<String> STATUSES = Set.of("LATE", "ABSENT_PERMISSION", "ABSENT_NO_PERMISSION");

    /**
     * 출결표의 학생 1명.
     * One student on the sheet.
     *
     * @param enrollmentId enrollment (the key to send back)
     * @param studentId    student
     * @param studentCode  student code
     * @param nameKh       Khmer name
     * @param nameLatin    Latin name
     * @param gender       M / F
     * @param status       PRESENT, LATE, ABSENT_PERMISSION or ABSENT_NO_PERMISSION
     * @param note         note (e.g. reason)
     */
    public record SheetRow(String enrollmentId, String studentId, String studentCode, String nameKh, String nameLatin,
            String gender, String status, String note) {
    }

    /**
     * 출결표.
     * Attendance sheet of a class on a date.
     *
     * @param classId     class
     * @param className   class name
     * @param date        date (ISO)
     * @param schoolDay   a day with classes
     * @param taken       attendance was saved for this day
     * @param version     session version (send back on save) or {@code null}
     * @param takenAt     first save
     * @param updatedAt   last correction
     * @param editable    the caller may save this sheet now
     * @param notEditable why not ({@code null} when editable): catalog code
     * @param students    students enrolled on that date, by name
     * @param totals      counts
     */
    public record Sheet(String classId, String className, String date, boolean schoolDay, boolean taken,
            Integer version, String takenAt, String updatedAt, boolean editable, String notEditable,
            List<SheetRow> students, Totals totals) {
    }

    /**
     * 집계.
     * Counts.
     *
     * @param students           students
     * @param present            present
     * @param late               late
     * @param absentPermission   absent with permission
     * @param absentNoPermission absent without permission
     */
    public record Totals(int students, int present, int late, int absentPermission, int absentNoPermission) {
    }

    /**
     * 저장할 표시 1개 (출석 학생은 보내지 않음).
     * One mark to save; present students are not sent.
     *
     * @param enrollmentId enrollment
     * @param status       LATE, ABSENT_PERMISSION or ABSENT_NO_PERMISSION
     * @param note         optional note
     */
    public record Mark(long enrollmentId, String status, String note) {
    }

    /**
     * 학교 일일 현황의 학급 1개.
     * One class in the director's daily status.
     *
     * @param classId            class
     * @param className          name
     * @param gradeId            grade
     * @param students           students enrolled on the date
     * @param taken              attendance taken
     * @param takenAt            when
     * @param late               late
     * @param absentPermission   absent with permission
     * @param absentNoPermission absent without permission
     */
    public record DailyClass(String classId, String className, int gradeId, int students, boolean taken,
            String takenAt, int late, int absentPermission, int absentNoPermission) {
    }

    /**
     * 학교 일일 현황.
     * Director's daily status: which classes have and have not taken attendance, with counts.
     *
     * @param schoolId  school
     * @param date      date
     * @param schoolDay a day with classes
     * @param classes   classes by grade and name
     * @param taken     classes that took attendance
     * @param notTaken  classes that did not
     * @param absent    absent students (with or without permission)
     * @param late      late students
     */
    public record DailyStatus(String schoolId, String date, boolean schoolDay, List<DailyClass> classes, int taken,
            int notTaken, int absent, int late) {
    }

    /**
     * 학생 결석·지각 1건.
     * One absence or late arrival of a student.
     *
     * @param date      date
     * @param status    status
     * @param note      note
     * @param className class
     */
    public record StudentMark(String date, String status, String note, String className) {
    }

    /**
     * 학생 기간 출결.
     * A student's absences and late arrivals in a date range.
     *
     * @param studentId student
     * @param from      first day
     * @param to        last day
     * @param marks     marks by date
     * @param late      late count
     * @param absentPermission   absent with permission
     * @param absentNoPermission absent without permission
     */
    public record StudentAttendance(String studentId, String from, String to, List<StudentMark> marks, int late,
            int absentPermission, int absentNoPermission) {
    }

    /**
     * 월 합계 학생 1명.
     * Monthly totals of one student.
     *
     * @param enrollmentId       enrollment
     * @param studentId          student
     * @param studentCode        code
     * @param nameKh             Khmer name
     * @param late               late
     * @param absentPermission   absent with permission
     * @param absentNoPermission absent without permission
     */
    public record MonthRow(String enrollmentId, String studentId, String studentCode, String nameKh, int late,
            int absentPermission, int absentNoPermission) {
    }

    /**
     * 학급 월 합계 (생활기록부용).
     * Monthly totals of a class (for the report book).
     *
     * @param classId    class
     * @param month      month (yyyy-MM)
     * @param schoolDays school days in the month so far (inside the academic year, not after today)
     * @param daysTaken  school days with attendance taken
     * @param students   students enrolled at some point in the month
     */
    public record MonthSummary(String classId, String month, int schoolDays, int daysTaken, List<MonthRow> students) {
    }

    private record ClassInfo(long id, long schoolId, long yearId, String name, LocalDate yearStart, LocalDate yearEnd) {
    }

    private record Session(long id, int version, String takenAt, String updatedAt) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final SchoolDaysService schoolDays;
    private final Clock clock;
    private final AbsenceAlertJob alerts;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc       JDBC client
     * @param guard      access guard
     * @param audit      audit log
     * @param schoolDays school days (cached)
     * @param clock      clock (dates in Cambodia time)
     * @param alerts     absence alerts to guardians (queued, sent later)
     */
    public AttendanceService(JdbcClient jdbc, AccessGuard guard, AuditService audit, SchoolDaysService schoolDays,
            Clock clock, AbsenceAlertJob alerts) {
        this.alerts = alerts;
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.schoolDays = schoolDays;
        this.clock = clock;
    }

    // ---------------------------------------------------------------------------------------------
    // Sheet (API-ATT-01 / 02)
    // ---------------------------------------------------------------------------------------------

    /**
     * 출결표 (모두 출석 기본, 저장 여부와 수정 가능 여부 포함).
     * The sheet: every student enrolled on the date, PRESENT unless marked; says whether attendance was taken
     * and whether the caller may save it now.
     *
     * @param classId class
     * @param date    date
     * @return the sheet
     */
    // req: API-ATT-01, FR-ATT-001
    @Transactional(readOnly = true)
    public Sheet sheet(long classId, LocalDate date) {
        ClassInfo cls = classInfo(classId);
        requireView(cls.schoolId());
        return buildSheet(cls, date);
    }

    /**
     * 출결 저장: 결석·지각 목록을 통째로 교체 (한 트랜잭션, 버전 확인).
     * Saves the sheet: creates or updates the day's session (version check) and replaces the list of late /
     * absent students in one transaction. Students not in the list are present.
     *
     * @param classId class
     * @param date    date
     * @param version the version read (required when attendance was already taken)
     * @param marks   late / absent students
     * @return the saved sheet
     */
    // req: API-ATT-02, FR-ATT-001..004, BR-020..026
    @Transactional
    public Sheet save(long classId, LocalDate date, Integer version, List<Mark> marks) {
        ClassInfo cls = classInfo(classId);
        CurrentUser user = guard.require(TAKE);
        guard.requireSchool(TAKE, cls.schoolId());
        String refused = whyNotEditable(cls, date, user);
        if (refused != null) {
            throw refusal(refused, date);
        }
        Map<Long, String> enrolled = enrolledNames(cls, date);
        Map<Long, Mark> byEnrollment = new LinkedHashMap<>();
        for (int i = 0; i < marks.size(); i++) {
            Mark m = marks.get(i);
            if (!STATUSES.contains(m.status())) {
                throw fieldError("absences[" + i + "].status", FieldErrorCode.INVALID_VALUE);
            }
            if (byEnrollment.put(m.enrollmentId(), m) != null) {
                throw fieldError("absences[" + i + "].enrollmentId", FieldErrorCode.INVALID_VALUE);
            }
            if (!enrolled.containsKey(m.enrollmentId())) {
                String name = jdbc.sql("""
                                select s.name_kh from enrollments e join students s on s.id = e.student_id where e.id = ?""")
                        .param(m.enrollmentId()).query(String.class).optional().orElse("?");
                throw new ApiException(ErrorCode.STUDENT_NOT_IN_CLASS,
                        Map.of("studentName", name, "date", date.toString()));
            }
        }

        Session existing = session(cls, date);
        long sessionId;
        Map<Long, String> before = Map.of();
        if (existing == null) {
            GeneratedKeyHolder keys = new GeneratedKeyHolder();
            try {
                jdbc.sql("""
                                insert into attendance_sessions (academic_year_id, class_id, school_id, attendance_date,
                                                                 taken_by)
                                values (?, ?, ?, ?, ?)""")
                        .param(cls.yearId()).param(cls.id()).param(cls.schoolId()).param(date).param(user.userId())
                        .update(keys, "id");
            } catch (DuplicateKeyException e) {
                // someone saved the same class and day a moment ago: reload and decide
                throw new ApiException(ErrorCode.VERSION_CONFLICT);
            }
            sessionId = keys.getKeyAs(Number.class).longValue();
        } else {
            if (version == null || version != existing.version()) {
                throw new ApiException(ErrorCode.VERSION_CONFLICT);
            }
            int rows = jdbc.sql("""
                            update attendance_sessions set version = version + 1, updated_by = ?,
                                   updated_at = current_timestamp
                            where academic_year_id = ? and id = ? and version = ?""")
                    .param(user.userId()).param(cls.yearId()).param(existing.id()).param(version).update();
            if (rows == 0) {
                throw new ApiException(ErrorCode.VERSION_CONFLICT);
            }
            sessionId = existing.id();
            before = recordSummary(cls.yearId(), sessionId);
            jdbc.sql("delete from attendance_records where academic_year_id = ? and attendance_session_id = ?")
                    .param(cls.yearId()).param(sessionId).update();
        }
        for (Mark m : byEnrollment.values()) {
            jdbc.sql("""
                            insert into attendance_records (academic_year_id, attendance_session_id, enrollment_id, school_id,
                                                            attendance_date, status, note)
                            values (?, ?, ?, ?, ?, ?, ?)""")
                    .param(cls.yearId()).param(sessionId).param(m.enrollmentId()).param(cls.schoolId()).param(date)
                    .param(m.status()).param(blankToNull(m.note()))
                    .update();
        }
        // FR-ATT-007: the alert job runs 30 minutes later and reads the sheet as it is then (only a job row here)
        alerts.schedule(cls.schoolId(), cls.yearId(), sessionId, date,
                byEnrollment.values().stream().anyMatch(m -> m.status().startsWith("ABSENT")));
        if (existing != null) {
            Map<Long, String> after = recordSummary(cls.yearId(), sessionId);
            if (!after.equals(before)) {
                // BR-025: a correction is audited with before / after; the first entry is not
                audit.record(AuditEntry.of("UPDATE", "attendance_sessions", sessionId, cls.schoolId(),
                        Map.of("date", date.toString(), "marks", text(before)),
                        Map.of("date", date.toString(), "marks", text(after))));
            }
        }
        return buildSheet(cls, date);
    }

    // ---------------------------------------------------------------------------------------------
    // Reports (API-ATT-03 / 04 / 05)
    // ---------------------------------------------------------------------------------------------

    /**
     * 교장 일일 현황 (학교 1개, 쿼리 1개).
     * Director's daily status of a school: classes of the academic year containing the date, with whether
     * attendance was taken and the counts — one query.
     *
     * @param schoolId school
     * @param date     date
     * @return the status
     */
    // req: API-ATT-03, FR-ATT-005
    @Transactional(readOnly = true)
    public DailyStatus daily(long schoolId, LocalDate date) {
        requireView(schoolId);
        List<DailyClass> classes = jdbc.sql("""
                        select c.id, c.name, c.grade_id,
                               (select count(*) from enrollments e where e.class_id = c.id and e.enrolled_on <= ?
                                  and (e.left_on is null or e.left_on >= ?)),
                               se.id, se.taken_at,
                               coalesce(r.late, 0), coalesce(r.ap, 0), coalesce(r.anp, 0)
                        from classes c
                        join academic_years y on y.id = c.academic_year_id
                        left join attendance_sessions se on se.academic_year_id = c.academic_year_id
                             and se.class_id = c.id and se.attendance_date = ?
                        left join (select attendance_session_id sid, academic_year_id yid,
                                          sum(case when status = 'LATE' then 1 else 0 end) late,
                                          sum(case when status = 'ABSENT_PERMISSION' then 1 else 0 end) ap,
                                          sum(case when status = 'ABSENT_NO_PERMISSION' then 1 else 0 end) anp
                                   from attendance_records where school_id = ? and attendance_date = ?
                                   group by attendance_session_id, academic_year_id) r
                             on r.sid = se.id and r.yid = se.academic_year_id
                        where c.school_id = ? and y.start_date <= ? and y.end_date >= ?
                        order by c.grade_id, c.name""")
                .param(date).param(date).param(date).param(schoolId).param(date).param(schoolId).param(date).param(date)
                .query((rs, n) -> new DailyClass(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getInt(4),
                        rs.getObject(5) != null,
                        rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toInstant().toString(),
                        rs.getInt(7), rs.getInt(8), rs.getInt(9)))
                .list();
        int taken = (int) classes.stream().filter(DailyClass::taken).count();
        return new DailyStatus(String.valueOf(schoolId), date.toString(), schoolDays.calendar().isSchoolDay(date),
                classes, taken, classes.size() - taken,
                classes.stream().mapToInt(c -> c.absentPermission() + c.absentNoPermission()).sum(),
                classes.stream().mapToInt(DailyClass::late).sum());
    }

    /**
     * 학생 기간 출결 (최대 1년).
     * A student's absences and late arrivals between two dates (at most one year).
     *
     * @param studentId student
     * @param from      first day
     * @param to        last day
     * @return the marks and totals
     */
    // req: API-ATT-04
    @Transactional(readOnly = true)
    public StudentAttendance student(long studentId, LocalDate from, LocalDate to) {
        long schoolId = jdbc.sql("select school_id from students where id = ?").param(studentId).query(Long.class)
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        requireView(schoolId);
        if (to.isBefore(from)) {
            throw new ApiException(ErrorCode.INVALID_DATE_RANGE);
        }
        if (ChronoUnit.DAYS.between(from, to) > 366) {
            throw fieldError("to", FieldErrorCode.INVALID_VALUE);
        }
        List<StudentMark> marks = jdbc.sql("""
                        select r.attendance_date, r.status, r.note, c.name
                        from attendance_records r
                        join enrollments e on e.id = r.enrollment_id
                        join classes c on c.id = e.class_id
                        where e.student_id = ? and r.attendance_date between ? and ?
                        order by r.attendance_date""")
                .param(studentId).param(from).param(to)
                .query((rs, n) -> new StudentMark(rs.getDate(1).toLocalDate().toString(), rs.getString(2),
                        rs.getString(3), rs.getString(4)))
                .list();
        return new StudentAttendance(String.valueOf(studentId), from.toString(), to.toString(), marks,
                count(marks, "LATE"), count(marks, "ABSENT_PERMISSION"), count(marks, "ABSENT_NO_PERMISSION"));
    }

    /**
     * 학급 월 합계 (수업일만).
     * Monthly totals per student of a class, counting school days only.
     *
     * @param classId class
     * @param month   month
     * @return the summary
     */
    // req: API-ATT-05, FR-ATT-006
    @Transactional(readOnly = true)
    public MonthSummary month(long classId, YearMonth month) {
        ClassInfo cls = classInfo(classId);
        requireView(cls.schoolId());
        SchoolCalendar calendar = schoolDays.calendar();
        LocalDate today = SchoolTime.today(clock);
        LocalDate first = max(month.atDay(1), cls.yearStart());
        LocalDate last = min(min(month.atEndOfMonth(), cls.yearEnd()), today);
        Set<LocalDate> days = new HashSet<>();
        for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) {
            if (calendar.isSchoolDay(d)) {
                days.add(d);
            }
        }
        int daysTaken = (int) jdbc.sql("""
                        select attendance_date from attendance_sessions
                        where academic_year_id = ? and class_id = ? and attendance_date between ? and ?""")
                .param(cls.yearId()).param(cls.id()).param(month.atDay(1)).param(month.atEndOfMonth())
                .query((rs, n) -> rs.getDate(1).toLocalDate()).list().stream().filter(days::contains).count();
        Map<Long, int[]> counts = new HashMap<>();
        jdbc.sql("""
                        select enrollment_id, attendance_date, status from attendance_records r
                        where academic_year_id = ? and school_id = ? and attendance_date between ? and ?
                          and exists (select 1 from attendance_sessions s where s.academic_year_id = r.academic_year_id
                                      and s.id = r.attendance_session_id and s.class_id = ?)""")
                .param(cls.yearId()).param(cls.schoolId()).param(month.atDay(1)).param(month.atEndOfMonth())
                .param(cls.id())
                .query((rs, n) -> {
                    if (days.contains(rs.getDate(2).toLocalDate())) {
                        int[] c = counts.computeIfAbsent(rs.getLong(1), k -> new int[3]);
                        switch (rs.getString(3)) {
                            case "LATE" -> c[0]++;
                            case "ABSENT_PERMISSION" -> c[1]++;
                            default -> c[2]++;
                        }
                    }
                    return 1;
                })
                .list();
        List<MonthRow> rows = jdbc.sql("""
                        select e.id, s.id, s.student_code, s.name_kh
                        from enrollments e join students s on s.id = e.student_id
                        where e.class_id = ? and e.enrolled_on <= ? and (e.left_on is null or e.left_on >= ?)
                        order by s.name_kh, s.id""")
                .param(cls.id()).param(month.atEndOfMonth()).param(month.atDay(1))
                .query((rs, n) -> {
                    int[] c = counts.getOrDefault(rs.getLong(1), new int[3]);
                    return new MonthRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), c[0], c[1],
                            c[2]);
                })
                .list();
        return new MonthSummary(String.valueOf(classId), month.toString(), days.size(), daysTaken, rows);
    }

    // ------------------------------------------------------------------------------------------------

    private Sheet buildSheet(ClassInfo cls, LocalDate date) {
        Session session = session(cls, date);
        Map<Long, String[]> marks = new HashMap<>();
        if (session != null) {
            jdbc.sql("""
                            select enrollment_id, status, note from attendance_records
                            where academic_year_id = ? and attendance_session_id = ?""")
                    .param(cls.yearId()).param(session.id())
                    .query((rs, n) -> marks.put(rs.getLong(1), new String[] {rs.getString(2), rs.getString(3)}))
                    .list();
        }
        List<SheetRow> rows = jdbc.sql("""
                        select e.id, s.id, s.student_code, s.name_kh, s.name_latin, s.gender
                        from enrollments e join students s on s.id = e.student_id
                        where e.class_id = ? and e.enrolled_on <= ? and (e.left_on is null or e.left_on >= ?)
                        order by s.name_kh, s.id""")
                .param(cls.id()).param(date).param(date)
                .query((rs, n) -> {
                    String[] m = marks.get(rs.getLong(1));
                    return new SheetRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                            rs.getString(5), rs.getString(6), m == null ? "PRESENT" : m[0], m == null ? null : m[1]);
                })
                .list();
        String refused = CurrentUsers.require().has(TAKE) ? whyNotEditable(cls, date, CurrentUsers.require())
                : ErrorCode.FORBIDDEN.name();
        int late = (int) rows.stream().filter(r -> "LATE".equals(r.status())).count();
        int ap = (int) rows.stream().filter(r -> "ABSENT_PERMISSION".equals(r.status())).count();
        int anp = (int) rows.stream().filter(r -> "ABSENT_NO_PERMISSION".equals(r.status())).count();
        return new Sheet(String.valueOf(cls.id()), cls.name(), date.toString(), schoolDays.calendar().isSchoolDay(date),
                session != null, session == null ? null : session.version(),
                session == null ? null : session.takenAt(), session == null ? null : session.updatedAt(),
                refused == null, refused, rows, new Totals(rows.size(), rows.size() - late - ap - anp, late, ap, anp));
    }

    /**
     * 저장 불가 사유 (가능하면 null): 날짜 규칙, 담당 학급, 수정 기한.
     * Why the caller may not save this sheet now, or {@code null}: date rules (BR-024, school day), assignment
     * (BR-023) and the correction window (BR-025).
     */
    private String whyNotEditable(ClassInfo cls, LocalDate date, CurrentUser user) {
        LocalDate today = SchoolTime.today(clock);
        if (date.isAfter(today)) {
            return ErrorCode.ATTENDANCE_DATE_IN_FUTURE.name();
        }
        if (date.isBefore(cls.yearStart()) || date.isAfter(cls.yearEnd())) {
            return ErrorCode.ATTENDANCE_OUTSIDE_YEAR.name();
        }
        if (!schoolDays.calendar().isSchoolDay(date)) {
            return ErrorCode.ATTENDANCE_NOT_SCHOOL_DAY.name();
        }
        if (!managesSchool(cls.schoolId()) && !teaches(cls.id(), user.userId())) {
            return ErrorCode.NOT_ASSIGNED_TO_CLASS.name();
        }
        if (!isDirector(user, cls.schoolId()) && date.isBefore(today.minusDays(TEACHER_DAYS_BACK))) {
            return ErrorCode.ATTENDANCE_TOO_OLD.name();
        }
        return null;
    }

    private static ApiException refusal(String code, LocalDate date) {
        ErrorCode error = ErrorCode.valueOf(code);
        return switch (error) {
            case ATTENDANCE_TOO_OLD -> new ApiException(error, Map.of("days", TEACHER_DAYS_BACK));
            case ATTENDANCE_NOT_SCHOOL_DAY -> new ApiException(error, Map.of("date", date.toString()));
            default -> new ApiException(error);
        };
    }

    /** CLASS_MANAGE for this school (director, admin staff, nationwide): may take attendance for any class. */
    private boolean managesSchool(long schoolId) {
        if (!CurrentUsers.require().has("CLASS_MANAGE")) {
            return false;
        }
        try {
            guard.requireSchool("CLASS_MANAGE", schoolId);
            return true;
        } catch (ApiException e) {
            return false;
        }
    }

    /** Homeroom teacher or subject teacher of the class (BR-023), through the user's staff record. */
    private boolean teaches(long classId, long userId) {
        return jdbc.sql("""
                        select count(*) from staff st
                        where st.user_id = ?
                          and (exists (select 1 from classes c where c.id = ? and c.homeroom_staff_id = st.id)
                               or exists (select 1 from teaching_assignments t where t.class_id = ? and t.staff_id = st.id))""")
                .param(userId).param(classId).param(classId).query(Integer.class).single() > 0;
    }

    /** AMB-001: only the director (of this school, or a nationwide role) corrects older dates. */
    private static boolean isDirector(CurrentUser user, long schoolId) {
        return user.roles().stream().anyMatch(g -> g.nationwide()
                || ("SCHOOL_DIRECTOR".equals(g.roleCode()) && Objects.equals(g.scopeId(), schoolId)));
    }

    private void requireView(long schoolId) {
        CurrentUser user = CurrentUsers.require();
        guard.requireSchool(user.has(VIEW) ? VIEW : TAKE, schoolId);
    }

    private ClassInfo classInfo(long classId) {
        return jdbc.sql("""
                        select c.id, c.school_id, c.academic_year_id, c.name, y.start_date, y.end_date
                        from classes c join academic_years y on y.id = c.academic_year_id where c.id = ?""")
                .param(classId)
                .query((rs, n) -> new ClassInfo(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4),
                        rs.getDate(5).toLocalDate(), rs.getDate(6).toLocalDate()))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private Session session(ClassInfo cls, LocalDate date) {
        return jdbc.sql("""
                        select id, version, taken_at, updated_at from attendance_sessions
                        where academic_year_id = ? and class_id = ? and attendance_date = ? and session = 'FULL_DAY'""")
                .param(cls.yearId()).param(cls.id()).param(date)
                .query((rs, n) -> new Session(rs.getLong(1), rs.getInt(2), rs.getTimestamp(3).toInstant().toString(),
                        rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant().toString()))
                .optional().orElse(null);
    }

    private Map<Long, String> enrolledNames(ClassInfo cls, LocalDate date) {
        Map<Long, String> names = new HashMap<>();
        jdbc.sql("""
                        select e.id, s.name_kh from enrollments e join students s on s.id = e.student_id
                        where e.class_id = ? and e.enrolled_on <= ? and (e.left_on is null or e.left_on >= ?)""")
                .param(cls.id()).param(date).param(date)
                .query((rs, n) -> names.put(rs.getLong(1), rs.getString(2)))
                .list();
        return names;
    }

    private Map<Long, String> recordSummary(long yearId, long sessionId) {
        Map<Long, String> m = new TreeMap<>();
        jdbc.sql("""
                        select enrollment_id, status from attendance_records
                        where academic_year_id = ? and attendance_session_id = ?""")
                .param(yearId).param(sessionId)
                .query((rs, n) -> m.put(rs.getLong(1), rs.getString(2)))
                .list();
        return m;
    }

    private static List<String> text(Map<Long, String> marks) {
        List<String> out = new ArrayList<>();
        marks.forEach((k, v) -> out.add(k + ":" + v));
        return out;
    }

    private static int count(List<StudentMark> marks, String status) {
        return (int) marks.stream().filter(m -> status.equals(m.status())).count();
    }

    private static LocalDate max(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static ApiException fieldError(String field, FieldErrorCode code) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(), List.of(FieldViolation.of(field, code)),
                Map.of());
    }
}
