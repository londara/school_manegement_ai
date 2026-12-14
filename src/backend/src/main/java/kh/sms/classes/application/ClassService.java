package kh.sms.classes.application;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.shared.cache.CacheSpec;
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.security.AccessGuard;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 학급·등록: 학교·학년도별 학급, 학생 등록(동시에 ACTIVE 1개), 반 이동, 중퇴(사유 필수).
 * Classes and enrollments: classes per school and year (grade, track, shift, homeroom teacher), enrolling
 * students (a student is ACTIVE in one class only), moving between classes of the same school, year and
 * grade, and leaving (drop-out needs a date and reason).
 *
 * <p>The class list of a school and year is cached for one hour; every change to a class or an enrollment
 * clears exactly that entry (after commit), never the whole cache.
 */
// req: FR-CLS-001..003, BR-002, BR-004, API-CLS-01..08, API §6.3
@Service
public class ClassService {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ClassService.class);

    static final String CLASS_MANAGE = "CLASS_MANAGE";
    static final String STUDENT_VIEW = "STUDENT_VIEW";
    static final String CLASSES_CACHE = "school-classes";
    private static final Set<String> SHIFTS = Set.of("MORNING", "AFTERNOON", "FULL_DAY");

    /**
     * 학급 목록 행.
     * A class in the list.
     *
     * @param id           class ID
     * @param name         name (7A …)
     * @param gradeId      grade
     * @param trackId      track (grades 10–12)
     * @param shift        shift
     * @param homeroomId   homeroom teacher (staff ID)
     * @param homeroomName homeroom teacher's name
     * @param room         room
     * @param students     ACTIVE students
     */
    public record ClassRow(String id, String name, int gradeId, String trackId, String shift, String homeroomId,
            String homeroomName, String room, int students) {
    }

    /**
     * 학급 목록 (캐시 값).
     * Classes of a school and year (cache value).
     *
     * @param academicYearId year
     * @param items          classes by grade and name
     */
    public record ClassList(String academicYearId, List<ClassRow> items) {
    }

    /**
     * 학급 상세.
     * Class details.
     *
     * @param id             class ID
     * @param schoolId       school
     * @param academicYearId year
     * @param name           name
     * @param gradeId        grade
     * @param trackId        track
     * @param shift          shift
     * @param homeroomId     homeroom teacher
     * @param homeroomName   homeroom teacher's name
     * @param room           room
     * @param students       ACTIVE students
     * @param girls          ACTIVE girls
     * @param version        version for optimistic locking
     */
    public record ClassDetail(String id, String schoolId, String academicYearId, String name, int gradeId,
            String trackId, String shift, String homeroomId, String homeroomName, String room, int students,
            int girls, int version) {
    }

    /**
     * 학급 생성·수정 값.
     * Class values ({@code null} keeps a value on update; grade, track and year never change).
     *
     * @param academicYearId year (create)
     * @param gradeId        grade (create)
     * @param trackId        track (create)
     * @param name           name
     * @param shift          shift
     * @param homeroomId     homeroom teacher (staff ID)
     * @param clearHomeroom  remove the homeroom teacher (update)
     * @param room           room
     */
    public record ClassValues(Long academicYearId, Integer gradeId, Integer trackId, String name, String shift,
            Long homeroomId, boolean clearHomeroom, String room) {
    }

    /**
     * 학급의 학생.
     * An ACTIVE student of a class.
     *
     * @param enrollmentId enrollment
     * @param studentId    student
     * @param studentCode  code
     * @param nameKh       Khmer name
     * @param nameLatin    Latin name
     * @param gender       M / F
     * @param dateOfBirth  date of birth
     * @param repeater     repeating the grade
     * @param version      enrollment version
     */
    public record ClassStudent(String enrollmentId, String studentId, String studentCode, String nameKh,
            String nameLatin, String gender, String dateOfBirth, boolean repeater, int version) {
    }

    /**
     * 등록 변경 값.
     * Enrollment change.
     *
     * @param status      DROPPED_OUT or COMPLETED ({@code null} = keep)
     * @param leftOn      date the student left (default today)
     * @param leaveReason reason (required for DROPPED_OUT)
     * @param repeater    repeater flag ({@code null} = keep)
     */
    public record EnrollmentChange(String status, LocalDate leftOn, String leaveReason, Boolean repeater) {
    }

    /** 캐시 정의. Cache definition. */
    @Configuration(proxyBeanMethods = false)
    static class Caches {
        @Bean
        CacheSpec schoolClassesCache() {
            return new CacheSpec(CLASSES_CACHE, Duration.ofHours(1), ClassList.class);
        }
    }

    record ClassKey(long id, long schoolId, long yearId, int gradeId) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final CacheManager caches;
    private final Clock clock;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc   JDBC client
     * @param guard  access guard
     * @param audit  audit log
     * @param caches cache manager
     * @param clock  clock (default dates are Cambodia dates)
     */
    public ClassService(JdbcClient jdbc, AccessGuard guard, AuditService audit, CacheManager caches, Clock clock) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.caches = caches;
        this.clock = clock;
    }

    /**
     * 학교·학년도의 학급 목록 (캐시 1시간). 학년도 생략 = 현재 학년도.
     * Classes of a school for a year (cached one hour); without a year, the current year.
     *
     * @param schoolId school
     * @param yearId   year or {@code null}
     * @return the classes
     */
    // req: API-CLS-01, NFR-PERF-01
    @Transactional(readOnly = true)
    public ClassList list(long schoolId, Long yearId) {
        guard.requireSchool(STUDENT_VIEW, schoolId);
        long year = yearId != null ? yearId : currentYear();
        Cache cache = caches.getCache(CLASSES_CACHE);
        String key = schoolId + ":" + year;
        ClassList cached = cacheGet(cache, key);
        if (cached != null) {
            return cached;
        }
        ClassList fresh = new ClassList(String.valueOf(year), jdbc.sql("""
                        select c.id, c.name, c.grade_id, c.track_id, c.shift, c.homeroom_staff_id, st.name_kh, c.room,
                               (select count(*) from enrollments e where e.class_id = c.id and e.status = 'ACTIVE')
                        from classes c left join staff st on st.id = c.homeroom_staff_id
                        where c.school_id = ? and c.academic_year_id = ?
                        order by c.grade_id, c.name""")
                .param(schoolId).param(year)
                .query((rs, n) -> new ClassRow(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getInt(9)))
                .list());
        cachePut(cache, key, fresh);
        return fresh;
    }

    /**
     * 학급 상세 (범위 밖이면 NOT_FOUND).
     * Class details; {@code NOT_FOUND} outside the caller's scope.
     *
     * @param classId class
     * @return details
     */
    // req: API-CLS-02
    @Transactional(readOnly = true)
    public ClassDetail get(long classId) {
        ClassKey key = key(classId);
        guard.requireSchool(STUDENT_VIEW, key.schoolId());
        return detail(classId);
    }

    /**
     * 학급 생성. 학교가 가르치는 학년, 계열 규칙, 학교·학년도 안 고유 이름, 담임은 이 학교 교직원.
     * Creates a class: the grade must belong to a level the school teaches, grades with tracks need a track
     * (EXT-003), the name is unique in the school and year, and the homeroom teacher must work at the school.
     *
     * @param schoolId school
     * @param v        values
     * @return the class
     */
    // req: API-CLS-03, FR-CLS-001, EXT-003
    @Transactional
    public ClassDetail create(long schoolId, ClassValues v) {
        guard.requireSchool(CLASS_MANAGE, schoolId);
        if (jdbc.sql("select count(*) from academic_years where id = ?").param(v.academicYearId())
                .query(Integer.class).single() == 0) {
            throw fieldError("academicYearId", FieldErrorCode.INVALID_VALUE);
        }
        Boolean hasTracks = jdbc.sql("""
                        select g.has_tracks from grades g join school_levels sl on sl.level_id = g.level_id
                        where g.id = ? and sl.school_id = ?""")
                .param(v.gradeId()).param(schoolId).query(Boolean.class).optional()
                .orElseThrow(() -> fieldError("gradeId", FieldErrorCode.INVALID_VALUE));
        if (hasTracks != (v.trackId() != null)) {
            throw fieldError("trackId", hasTracks ? FieldErrorCode.REQUIRED : FieldErrorCode.INVALID_VALUE);
        }
        if (v.trackId() != null && jdbc.sql("select count(*) from tracks where id = ?").param(v.trackId())
                .query(Integer.class).single() == 0) {
            throw fieldError("trackId", FieldErrorCode.INVALID_VALUE);
        }
        String shift = v.shift() == null ? "MORNING" : v.shift();
        requireShift(shift);
        String name = v.name().trim();
        requireUniqueName(schoolId, v.academicYearId(), name, null);
        if (v.homeroomId() != null) {
            requireWorksAtSchool(v.homeroomId(), schoolId);
        }
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        insert into classes (school_id, academic_year_id, grade_id, track_id, name, shift,
                                             homeroom_staff_id, room)
                        values (?, ?, ?, ?, ?, ?, ?, ?)""")
                .param(schoolId).param(v.academicYearId()).param(v.gradeId()).param(v.trackId()).param(name)
                .param(shift).param(v.homeroomId()).param(blankToNull(v.room()))
                .update(keys, "id");
        long id = keys.getKeyAs(Number.class).longValue();
        ClassDetail created = detail(id);
        audit.record(AuditEntry.of("INSERT", "classes", id, schoolId, null, snapshot(created)));
        evictAfterCommit(schoolId, v.academicYearId());
        return created;
    }

    /**
     * 학급 수정 (버전 확인): 이름, 반 시간, 담임, 교실.
     * Updates a class with optimistic locking: name, shift, homeroom teacher, room.
     *
     * @param classId class
     * @param version version the client saw
     * @param v       values
     * @return the class
     */
    // req: API-CLS-04
    @Transactional
    public ClassDetail update(long classId, int version, ClassValues v) {
        ClassKey key = key(classId);
        guard.requireSchool(CLASS_MANAGE, key.schoolId());
        ClassDetail before = detail(classId);
        String name = v.name() != null ? v.name().trim() : before.name();
        if (!name.equals(before.name())) {
            requireUniqueName(key.schoolId(), key.yearId(), name, classId);
        }
        String shift = v.shift() != null ? v.shift() : before.shift();
        requireShift(shift);
        Long homeroom = v.clearHomeroom() ? null
                : v.homeroomId() != null ? v.homeroomId()
                : before.homeroomId() == null ? null : Long.valueOf(before.homeroomId());
        if (homeroom != null && !String.valueOf(homeroom).equals(before.homeroomId())) {
            requireWorksAtSchool(homeroom, key.schoolId());
        }
        int rows = jdbc.sql("""
                        update classes set name = ?, shift = ?, homeroom_staff_id = ?, room = ?, version = version + 1,
                               updated_at = current_timestamp
                        where id = ? and version = ?""")
                .param(name).param(shift).param(homeroom)
                .param(v.room() != null ? blankToNull(v.room()) : before.room())
                .param(classId).param(version)
                .update();
        if (rows == 0) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        ClassDetail after = detail(classId);
        Map<String, Object> b = snapshot(before);
        Map<String, Object> a = snapshot(after);
        Map<String, Object> oldData = new LinkedHashMap<>();
        Map<String, Object> newData = new LinkedHashMap<>();
        a.forEach((k, value) -> {
            if (!Objects.equals(b.get(k), value)) {
                oldData.put(k, b.get(k));
                newData.put(k, value);
            }
        });
        if (!newData.isEmpty()) {
            audit.record(AuditEntry.of("UPDATE", "classes", classId, key.schoolId(), oldData, newData));
        }
        evictAfterCommit(key.schoolId(), key.yearId());
        return after;
    }

    /**
     * 학급의 ACTIVE 학생 (이름순, 쿼리 1개).
     * ACTIVE students of a class sorted by Khmer name, in one query.
     *
     * @param classId class
     * @return students
     */
    // req: API-CLS-05
    @Transactional(readOnly = true)
    public List<ClassStudent> students(long classId) {
        guard.requireSchool(STUDENT_VIEW, key(classId).schoolId());
        return jdbc.sql("""
                        select e.id, s.id, s.student_code, s.name_kh, s.name_latin, s.gender, s.date_of_birth,
                               e.is_repeater, e.version
                        from enrollments e join students s on s.id = e.student_id
                        where e.class_id = ? and e.status = 'ACTIVE'
                        order by s.name_kh, s.id""")
                .param(classId)
                .query((rs, n) -> new ClassStudent(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getDate(7).toLocalDate().toString(),
                        rs.getBoolean(8), rs.getInt(9)))
                .list();
    }

    /**
     * 학생 등록 (여러 명, 전부 또는 전무). 이미 다른 학급에 ACTIVE 면 ALREADY_ENROLLED.
     * Enrolls one or more students of the school in the class, all or nothing. A student already ACTIVE in a
     * class fails the whole request with {@code ALREADY_ENROLLED} (BR-002).
     *
     * @param classId    class
     * @param studentIds students (current school = the class's school)
     * @param enrolledOn first day (default today)
     * @param repeater   repeating the grade
     * @return the class's students
     */
    // req: API-CLS-06, FR-CLS-002, BR-002
    @Transactional
    public List<ClassStudent> enroll(long classId, List<Long> studentIds, LocalDate enrolledOn, boolean repeater) {
        ClassKey key = key(classId);
        guard.requireSchool(CLASS_MANAGE, key.schoolId());
        LocalDate day = enrolledOn != null ? enrolledOn : SchoolTime.today(clock);
        for (Long studentId : new java.util.LinkedHashSet<>(studentIds)) {
            String name = jdbc.sql("select name_kh from students where id = ? and school_id = ?")
                    .param(studentId).param(key.schoolId()).query(String.class).optional()
                    .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
            jdbc.sql("""
                            select c.name, sc.name_kh from enrollments e join classes c on c.id = e.class_id
                            join schools sc on sc.id = c.school_id
                            where e.student_id = ? and (e.status = 'ACTIVE' or e.class_id = ?)""")
                    .param(studentId).param(classId)
                    .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).list().stream().findFirst()
                    .ifPresent(other -> {
                        throw alreadyEnrolled(name, other[0], other[1]);
                    });
            GeneratedKeyHolder keys = new GeneratedKeyHolder();
            try {
                jdbc.sql("""
                                insert into enrollments (student_id, class_id, school_id, enrolled_on, is_repeater)
                                values (?, ?, ?, ?, ?)""")
                        .param(studentId).param(classId).param(key.schoolId()).param(day).param(repeater)
                        .update(keys, "id");
            } catch (DuplicateKeyException e) {
                // Another request enrolled the student at the same moment (unique index ux_enrollments_active_student).
                throw alreadyEnrolled(name, "?", "?");
            }
            audit.record(AuditEntry.of("INSERT", "enrollments", keys.getKeyAs(Number.class).longValue(),
                    key.schoolId(), null, Map.of("studentId", studentId, "classId", classId, "enrolledOn",
                            day.toString(), "repeater", repeater)));
        }
        evictAfterCommit(key.schoolId(), key.yearId());
        return students(classId);
    }

    /**
     * 등록 상태 변경: 중퇴(날짜·사유 필수), 수료, 유급 표시.
     * Changes an enrollment: DROPPED_OUT (date and reason required, BR-004), COMPLETED, or the repeater flag.
     * Only an ACTIVE enrollment can change status ({@code ENROLLMENT_NOT_ACTIVE}). Transfers use their own flow.
     *
     * @param enrollmentId enrollment
     * @param version      version the client saw
     * @param change       the change
     * @return the class's students
     */
    // req: API-CLS-07, FR-CLS-003, BR-004
    @Transactional
    public List<ClassStudent> change(long enrollmentId, int version, EnrollmentChange change) {
        record Row(long classId, long schoolId, String status, LocalDate enrolledOn, boolean repeater) {
        }
        Row row = jdbc.sql("select class_id, school_id, status, enrolled_on, is_repeater from enrollments where id = ?")
                .param(enrollmentId)
                .query((rs, n) -> new Row(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getDate(4).toLocalDate(),
                        rs.getBoolean(5)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        guard.requireSchool(CLASS_MANAGE, row.schoolId());
        if (!"ACTIVE".equals(row.status())) {
            throw new ApiException(ErrorCode.ENROLLMENT_NOT_ACTIVE);
        }
        String status = change.status() == null ? row.status() : change.status();
        if (!Set.of("ACTIVE", "DROPPED_OUT", "COMPLETED").contains(status)) {
            throw fieldError("status", FieldErrorCode.INVALID_VALUE);
        }
        LocalDate leftOn = null;
        String reason = null;
        if ("DROPPED_OUT".equals(status)) {
            reason = blankToNull(change.leaveReason());
            if (reason == null) {
                throw new ApiException(ErrorCode.LEAVE_REASON_REQUIRED);
            }
            leftOn = change.leftOn() != null ? change.leftOn() : SchoolTime.today(clock);
            if (leftOn.isBefore(row.enrolledOn())) {
                throw new ApiException(ErrorCode.INVALID_DATE_RANGE);
            }
        }
        boolean repeater = change.repeater() != null ? change.repeater() : row.repeater();
        int rows = jdbc.sql("""
                        update enrollments set status = ?, left_on = ?, leave_reason = ?, is_repeater = ?,
                               version = version + 1, updated_at = current_timestamp
                        where id = ? and version = ?""")
                .param(status).param(leftOn).param(reason).param(repeater).param(enrollmentId).param(version)
                .update();
        if (rows == 0) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        Map<String, Object> newData = new LinkedHashMap<>();
        newData.put("status", status);
        newData.put("repeater", repeater);
        if (leftOn != null) {
            newData.put("leftOn", leftOn.toString());
            newData.put("leaveReason", reason);
        }
        audit.record(AuditEntry.of("UPDATE", "enrollments", enrollmentId, row.schoolId(),
                Map.of("status", row.status(), "repeater", row.repeater()), newData));
        ClassKey key = key(row.classId());
        evictAfterCommit(key.schoolId(), key.yearId());
        return students(row.classId());
    }

    /**
     * 같은 학교·학년도·학년의 다른 학급으로 이동 (등록 행의 학급을 바꾸고 감사에 남김).
     * Moves a student to another class of the same school, year and grade. The enrollment row keeps its history
     * (enrolled date, repeater flag); the change of class is recorded in the audit log.
     *
     * @param enrollmentId enrollment
     * @param toClassId    target class
     * @return the target class's students
     */
    // req: API-CLS-08, FR-CLS-002
    @Transactional
    public List<ClassStudent> move(long enrollmentId, long toClassId) {
        record Row(long classId, String status) {
        }
        Row row = jdbc.sql("select class_id, status from enrollments where id = ?").param(enrollmentId)
                .query((rs, n) -> new Row(rs.getLong(1), rs.getString(2))).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        ClassKey from = key(row.classId());
        guard.requireSchool(CLASS_MANAGE, from.schoolId());
        ClassKey to = key(toClassId);
        if (to.schoolId() != from.schoolId() || to.yearId() != from.yearId()) {
            throw fieldError("classId", FieldErrorCode.INVALID_VALUE);
        }
        if (to.gradeId() != from.gradeId()) {
            throw new ApiException(ErrorCode.GRADE_MISMATCH);
        }
        if (!"ACTIVE".equals(row.status())) {
            throw new ApiException(ErrorCode.ENROLLMENT_NOT_ACTIVE);
        }
        if (to.id() == from.id()) {
            return students(toClassId);
        }
        // only from the class and status read above: a move made meanwhile by someone else is a conflict, not
        // silently overwritten with a wrong "from" in the audit (release review CX-4-01)
        int moved = jdbc.sql("""
                        update enrollments set class_id = ?, version = version + 1, updated_at = current_timestamp
                        where id = ? and class_id = ? and status = 'ACTIVE'""")
                .param(toClassId).param(enrollmentId).param(from.id()).update();
        if (moved == 0) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        audit.record(AuditEntry.of("UPDATE", "enrollments", enrollmentId, from.schoolId(),
                Map.of("classId", from.id()), Map.of("classId", to.id())));
        evictAfterCommit(from.schoolId(), from.yearId());
        return students(toClassId);
    }

    // ------------------------------------------------------------------------------------------------

    /**
     * 현재 학년도 ID (없으면 NO_CURRENT_YEAR).
     * The current year; {@code NO_CURRENT_YEAR} when none is set.
     *
     * @return year ID
     */
    long currentYear() {
        return jdbc.sql("select id from academic_years where is_current").query(Long.class).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NO_CURRENT_YEAR));
    }

    ClassKey key(long classId) {
        return jdbc.sql("select id, school_id, academic_year_id, grade_id from classes where id = ?").param(classId)
                .query((rs, n) -> new ClassKey(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getInt(4)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    long schoolOf(long classId) {
        return key(classId).schoolId();
    }

    private ClassDetail detail(long classId) {
        return jdbc.sql("""
                        select c.id, c.school_id, c.academic_year_id, c.name, c.grade_id, c.track_id, c.shift,
                               c.homeroom_staff_id, st.name_kh, c.room,
                               (select count(*) from enrollments e where e.class_id = c.id and e.status = 'ACTIVE'),
                               (select count(*) from enrollments e join students s on s.id = e.student_id
                                where e.class_id = c.id and e.status = 'ACTIVE' and s.gender = 'F'),
                               c.version
                        from classes c left join staff st on st.id = c.homeroom_staff_id where c.id = ?""")
                .param(classId)
                .query((rs, n) -> new ClassDetail(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getInt(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9),
                        rs.getString(10), rs.getInt(11), rs.getInt(12), rs.getInt(13)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    /**
     * 교직원이 현재 이 학교에서 근무하는지 (아니면 TEACHER_NOT_IN_SCHOOL).
     * Fails with {@code TEACHER_NOT_IN_SCHOOL} unless the staff member has an open assignment at the school.
     *
     * @param staffId  staff
     * @param schoolId school
     */
    void requireWorksAtSchool(long staffId, long schoolId) {
        int n = jdbc.sql("select count(*) from school_staff where staff_id = ? and school_id = ? and end_date is null")
                .param(staffId).param(schoolId).query(Integer.class).single();
        if (n == 0) {
            String name = jdbc.sql("select name_kh from staff where id = ?").param(staffId).query(String.class)
                    .optional().orElse(String.valueOf(staffId));
            throw new ApiException(ErrorCode.TEACHER_NOT_IN_SCHOOL, Map.of("teacherName", name));
        }
    }

    private void requireUniqueName(long schoolId, long yearId, String name, Long exceptClassId) {
        int n = jdbc.sql("select count(*) from classes where school_id = ? and academic_year_id = ? and name = ? and id <> ?")
                .param(schoolId).param(yearId).param(name).param(exceptClassId == null ? -1L : exceptClassId)
                .query(Integer.class).single();
        if (n > 0) {
            throw new ApiException(ErrorCode.CLASS_NAME_TAKEN, Map.of("name", name));
        }
    }

    private static void requireShift(String shift) {
        if (!SHIFTS.contains(shift)) {
            throw fieldError("shift", FieldErrorCode.INVALID_VALUE);
        }
    }

    private static ApiException alreadyEnrolled(String student, String className, String schoolName) {
        return new ApiException(ErrorCode.ALREADY_ENROLLED,
                Map.of("studentName", student, "className", className, "schoolName", schoolName));
    }

    /**
     * 커밋 후 해당 학교·학년도 캐시 항목만 비움.
     * Clears the class-list entry of one school and year after the transaction commits.
     *
     * @param schoolId school
     * @param yearId   year
     */
    public void evictAfterCommit(long schoolId, long yearId) {
        Cache cache = caches.getCache(CLASSES_CACHE);
        if (cache == null) {
            return;
        }
        String key = schoolId + ":" + yearId;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safeEvict(cache, key);
                }
            });
        } else {
            safeEvict(cache, key);
        }
    }

    // Redis problems never fail a request: reads fall back to the database, writes stay committed (NFR-AVAIL-04).
    private static ClassList cacheGet(Cache cache, String key) {
        if (cache == null) {
            return null;
        }
        try {
            return cache.get(key, ClassList.class);
        } catch (RuntimeException e) {
            LOG.warn("Class-list cache read failed; reading from the database");
            return null;
        }
    }

    private static void cachePut(Cache cache, String key, ClassList value) {
        if (cache == null) {
            return;
        }
        try {
            cache.put(key, value);
        } catch (RuntimeException e) {
            LOG.warn("Class-list cache write failed");
        }
    }

    private static void safeEvict(Cache cache, String key) {
        try {
            cache.evict(key);
        } catch (RuntimeException e) {
            LOG.warn("Class-list cache evict failed; the entry expires within an hour");
        }
    }

    private static Map<String, Object> snapshot(ClassDetail c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", c.name());
        m.put("gradeId", c.gradeId());
        m.put("trackId", c.trackId());
        m.put("shift", c.shift());
        m.put("homeroomId", c.homeroomId());
        m.put("room", c.room());
        return m;
    }

    static ApiException fieldError(String field, FieldErrorCode code) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(), List.of(FieldViolation.of(field, code)),
                Map.of());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
