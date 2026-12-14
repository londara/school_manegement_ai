package kh.sms.scores.application;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 성적 입력: 학급·기간·과목별 성적표 1장을 통째로 저장.
 * Score entry: one sheet per class, test period and subject, saved whole in one transaction with a version check.
 * Every student active in the class at the end of the period is on the sheet. A score is 0..max (the class's
 * curriculum) with at most {@code score_decimals} decimals, or the student is absent — never both. A teacher
 * enters scores for subjects they are assigned to in the class (the homeroom teacher for every subject); a user
 * with {@code SCORE_APPROVE} for the school (the director) may enter any subject. Nothing changes while the
 * period is locked for the school. Corrections are audited (the first entry is not). Never cached (NFR-SCALE-05).
 */
// req: FR-SCO-001/002/005, BR-031..034, API-SCO-01..04, S4-T03
@Service
public class ScoreService {

    static final String ENTER = "SCORE_ENTER";
    static final String APPROVE = "SCORE_APPROVE";
    static final String VIEW = "RESULT_VIEW";
    /** Fallback when the {@code score_decimals} setting is missing. */
    static final int DEFAULT_DECIMALS = 2;

    /**
     * 성적표의 학생 1명.
     * One student on the sheet.
     *
     * @param enrollmentId enrollment (the key to send back)
     * @param studentId    student
     * @param studentCode  student code
     * @param nameKh       Khmer name
     * @param nameLatin    Latin name
     * @param gender       M / F
     * @param score        score, or {@code null} (absent or not entered)
     * @param isAbsent     absent from the test
     */
    public record SheetRow(String enrollmentId, String studentId, String studentCode, String nameKh,
            String nameLatin, String gender, BigDecimal score, boolean isAbsent) {
    }

    /**
     * 성적표.
     * Score sheet of one class, period and subject.
     *
     * @param classId       class
     * @param className     class name
     * @param gradeId       grade
     * @param periodId      test period
     * @param periodNameKh  period name (Khmer)
     * @param periodNameEn  period name (English)
     * @param subjectId     subject
     * @param subjectCode   subject code
     * @param subjectNameKh subject name (Khmer)
     * @param subjectNameEn subject name (English)
     * @param maxScore      max score for the class's grade and track
     * @param decimals      most decimals allowed in a score
     * @param locked        the period is locked for the school
     * @param version       sheet version (send back on save) or {@code null} before the first save
     * @param enteredAt     first save
     * @param updatedAt     last correction
     * @param editable      the caller may save this sheet now
     * @param notEditable   why not ({@code null} when editable): catalog code
     * @param students      students active at the end of the period, by name
     * @param entered       students with a score
     * @param absent        students marked absent
     */
    public record Sheet(String classId, String className, int gradeId, String periodId, String periodNameKh,
            String periodNameEn, String subjectId, String subjectCode, String subjectNameKh, String subjectNameEn,
            BigDecimal maxScore, int decimals, boolean locked, Integer version, String enteredAt, String updatedAt,
            boolean editable, String notEditable, List<SheetRow> students, int entered, int absent) {
    }

    /**
     * 저장할 1명: 점수 또는 결시.
     * One student to save: a score, or absent.
     *
     * @param enrollmentId enrollment
     * @param score        score, or {@code null}
     * @param absent       absent ({@code null} = false)
     */
    public record Entry(long enrollmentId, BigDecimal score, Boolean absent) {

        /**
         * 시험 결시 여부 ({@code null} 이면 아님).
         * Whether the student was absent from the test.
         *
         * @return absent from the test
         */
        public boolean isAbsent() {
            return Boolean.TRUE.equals(absent);
        }
    }

    /**
     * 행 검증 문제 1개.
     * One problem with one row.
     *
     * @param index     row number in the request (0-based)
     * @param code      error code of the row
     * @param violation field problem
     */
    public record RowProblem(int index, ErrorCode code, FieldViolation violation) {
    }

    /**
     * 완료 현황의 과목 1개.
     * One subject of the completion overview.
     *
     * @param subjectId        subject
     * @param subjectCode      code
     * @param subjectNameKh    Khmer name
     * @param subjectNameEn    English name
     * @param maxScore         max score
     * @param coefficient      coefficient
     * @param countedInAverage counted in the average
     * @param entered          students with a score
     * @param absent           students marked absent
     * @param missing          students with nothing yet
     * @param complete         every student has a score or is absent
     * @param updatedAt        last save of the sheet, or {@code null}
     */
    public record SubjectStatus(String subjectId, String subjectCode, String subjectNameKh, String subjectNameEn,
            BigDecimal maxScore, BigDecimal coefficient, boolean countedInAverage, int entered, int absent,
            int missing, boolean complete, String updatedAt) {
    }

    /**
     * 학급 성적 입력 완료 현황.
     * Which subjects of a class are complete for a period.
     *
     * @param classId          class
     * @param className        name
     * @param periodId         period
     * @param locked           locked for the school
     * @param students         students active at the end of the period
     * @param subjects         curriculum subjects in order
     * @param completeSubjects subjects complete
     */
    public record Overview(String classId, String className, String periodId, boolean locked, int students,
            List<SubjectStatus> subjects, int completeSubjects) {
    }

    /**
     * 학교 완료 현황의 학급 1개.
     * One class of the school's completion overview.
     *
     * @param classId          class
     * @param className        name
     * @param gradeId          grade
     * @param students         students active at the end of the period
     * @param subjects         curriculum subjects of the class's grade (and track)
     * @param completeSubjects subjects with a score or absent mark for every student
     * @param complete         every subject complete (and at least one student)
     */
    public record ClassStatus(String classId, String className, int gradeId, int students, int subjects,
            int completeSubjects, boolean complete) {
    }

    /**
     * 학교 성적 입력 완료 현황 (학급별).
     * Which classes of a school have every score of a period.
     *
     * @param schoolId        school
     * @param periodId        period
     * @param locked          locked for the school
     * @param classes         classes of the period's year, by grade then name
     * @param completeClasses classes complete
     */
    public record SchoolOverview(String schoolId, String periodId, boolean locked, List<ClassStatus> classes,
            int completeClasses) {
    }

    /**
     * 엑셀 가져오기 대상.
     * What an Excel import writes to.
     *
     * @param classId       class
     * @param schoolId      school
     * @param periodId      test period
     * @param subjectId     subject
     * @param maxScore      max score
     * @param decimals      most decimals
     * @param periodNameKh  period name (Khmer)
     * @param periodNameEn  period name (English)
     * @param subjectNameKh subject name (Khmer)
     * @param subjectNameEn subject name (English)
     * @param enrollments   enrollment of each student on the sheet, by student code
     * @param current       current values by enrollment
     * @param locked        the period is locked for the school
     */
    public record ImportTarget(long classId, long schoolId, long periodId, long subjectId, BigDecimal maxScore,
            int decimals, String periodNameKh, String periodNameEn, String subjectNameKh, String subjectNameEn,
            Map<String, Long> enrollments, Map<Long, Entry> current, boolean locked) {
    }

    /**
     * 학생 성적 1건.
     * One score of a student.
     *
     * @param periodId      period
     * @param periodNameKh  period name (Khmer)
     * @param periodNameEn  period name (English)
     * @param subjectId     subject
     * @param subjectCode   code
     * @param subjectNameKh Khmer name
     * @param subjectNameEn English name
     * @param score         score or {@code null}
     * @param isAbsent      absent
     * @param maxScore      max score ({@code null} if the curriculum changed since)
     * @param className     class
     */
    public record StudentScore(String periodId, String periodNameKh, String periodNameEn, String subjectId,
            String subjectCode, String subjectNameKh, String subjectNameEn, BigDecimal score, boolean isAbsent,
            BigDecimal maxScore, String className) {
    }

    /**
     * 학생의 학년도 성적.
     * A student's scores in a year.
     *
     * @param studentId student
     * @param yearId    year
     * @param scores    by period, then subject
     */
    public record StudentScores(String studentId, String yearId, List<StudentScore> scores) {
    }

    private record ClassInfo(long id, long schoolId, long yearId, int gradeId, Integer trackId, String name) {
    }

    private record Period(long id, long yearId, String nameKh, String nameEn, LocalDate end) {
    }

    private record Subject(long id, String code, String nameKh, String nameEn, BigDecimal max) {
    }

    private record SheetHead(long id, int version, String enteredAt, String updatedAt) {
    }

    private record Value(BigDecimal score, boolean absent) {
    }

    private final JdbcClient jdbc;
    private final JdbcTemplate batch;
    private final AccessGuard guard;
    private final AuditService audit;
    private final PeriodLockService locks;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc  JDBC client
     * @param batch JDBC template (row writes of a sheet as one batch)
     * @param guard access guard
     * @param audit audit log
     * @param locks per-school period locks
     */
    public ScoreService(JdbcClient jdbc, JdbcTemplate batch, AccessGuard guard, AuditService audit,
            PeriodLockService locks) {
        this.jdbc = jdbc;
        this.batch = batch;
        this.guard = guard;
        this.audit = audit;
        this.locks = locks;
    }

    // ---------------------------------------------------------------------------------------------
    // Sheet (API-SCO-01 / 02)
    // ---------------------------------------------------------------------------------------------

    /**
     * 성적표 (현재 점수, 만점, 잠금, 수정 가능 여부).
     * The sheet: every active student with their current score, the max score, the lock state and whether the
     * caller may save it now.
     *
     * @param classId   class
     * @param periodId  test period
     * @param subjectId subject
     * @return the sheet
     */
    // req: API-SCO-01, FR-SCO-001
    @Transactional(readOnly = true)
    public Sheet sheet(long classId, long periodId, long subjectId) {
        ClassInfo cls = classInfo(classId);
        requireView(cls.schoolId());
        Period period = period(periodId, cls);
        Subject subject = curriculumSubject(cls, subjectId);
        return buildSheet(cls, period, subject);
    }

    /**
     * 성적표 저장: 학생별 점수·결시를 통째로 교체 (한 트랜잭션, 버전 확인).
     * Saves the whole sheet in one transaction: students sent get their score or absent mark; students of the
     * sheet not sent lose theirs. The version read must match once the sheet exists.
     *
     * @param classId   class
     * @param periodId  test period
     * @param subjectId subject
     * @param version   version read ({@code null} before the first save)
     * @param entries   scores
     * @return the saved sheet
     */
    // req: API-SCO-02, FR-SCO-001/002, BR-031..034
    @Transactional
    public Sheet save(long classId, long periodId, long subjectId, Integer version, List<Entry> entries) {
        ClassInfo cls = classInfo(classId);
        CurrentUser user = requireEnter(cls.schoolId());
        Period period = period(periodId, cls);
        Subject subject = curriculumSubject(cls, subjectId);
        String refused = whyNotEditable(cls, period, subject, user);
        if (refused != null) {
            throw refusal(refused, period, subject);
        }
        int decimals = decimals();
        List<RowProblem> problems = check(entries, subject.max(), decimals);
        if (!problems.isEmpty()) {
            RowProblem first = problems.getFirst();
            throw new ApiException(first.code(), rowArgs(first.code(), subject, decimals),
                    problems.stream().map(RowProblem::violation).toList(), Map.of());
        }
        Map<Long, String> onSheet = activeStudents(cls, period.end());
        for (Entry e : entries) {
            if (!onSheet.containsKey(e.enrollmentId())) {
                String name = jdbc.sql("""
                                select s.name_kh from enrollments e join students s on s.id = e.student_id
                                where e.id = ?""")
                        .param(e.enrollmentId()).query(String.class).optional().orElse("?");
                throw new ApiException(ErrorCode.STUDENT_NOT_IN_CLASS,
                        Map.of("studentName", name, "date", period.end().toString()));
            }
        }
        try {
            write(cls, period, subject, user.userId(), null, version, entries, onSheet);
        } catch (DataAccessException e) {
            // the database trigger (V70): the period was locked for the school a moment ago
            if (lockedByDatabase(e)) {
                throw refusal(ErrorCode.PERIOD_LOCKED.name(), period, subject);
            }
            throw e;
        }
        return buildSheet(cls, period, subject);
    }

    /**
     * 엑셀 가져오기 시작 전 확인: 저장과 같은 권한·잠금·담당 과목 규칙.
     * Checks, before an Excel import is queued, that the caller may save this sheet now (same rules as a save:
     * permission, lock, assigned subject, subject in the curriculum).
     *
     * @param classId   class
     * @param periodId  test period
     * @param subjectId subject
     * @return the class's school
     */
    // req: API-SCO-05, BR-032, BR-034
    @Transactional(readOnly = true)
    public long checkImport(long classId, long periodId, long subjectId) {
        ClassInfo cls = classInfo(classId);
        CurrentUser user = requireEnter(cls.schoolId());
        Period period = period(periodId, cls);
        Subject subject = curriculumSubject(cls, subjectId);
        String refused = whyNotEditable(cls, period, subject, user);
        if (refused != null) {
            throw refusal(refused, period, subject);
        }
        return cls.schoolId();
    }

    /**
     * 가져오기 대상 (작업용, 사용자 없음): 학생 코드, 현재 값, 만점, 잠금.
     * What an import job needs, read in the worker's system scope (the user was checked when the job was queued):
     * the students on the sheet by student code, their current values, the max, decimals and the lock.
     *
     * @param classId   class
     * @param periodId  test period
     * @param subjectId subject
     * @return the target
     */
    // req: API-SCO-05
    public ImportTarget importTarget(long classId, long periodId, long subjectId) {
        ClassInfo cls = classInfo(classId);
        Period period = period(periodId, cls);
        Subject subject = curriculumSubject(cls, subjectId);
        Map<String, Long> byCode = new HashMap<>();
        jdbc.sql("""
                        select s.student_code, e.id from enrollments e join students s on s.id = e.student_id
                        where e.class_id = ? and e.enrolled_on <= ? and (e.left_on is null or e.left_on >= ?)""")
                .param(cls.id()).param(period.end()).param(period.end())
                .query((rs, n) -> byCode.put(rs.getString(1), rs.getLong(2)))
                .list();
        Map<Long, Entry> current = new LinkedHashMap<>();
        SheetHead head = sheetHead(cls, period, subject);
        if (head != null) {
            values(cls.yearId(), head.id()).forEach((enrollment, v) -> {
                if (byCode.containsValue(enrollment)) {
                    current.put(enrollment, new Entry(enrollment, v.score(), v.absent()));
                }
            });
        }
        return new ImportTarget(cls.id(), cls.schoolId(), period.id(), subject.id(), subject.max(), decimals(),
                period.nameKh(), period.nameEn(), subject.nameKh(), subject.nameEn(), byCode, current,
                locks.isLocked(cls.schoolId(), period.id()));
    }

    /**
     * 가져온 점수 저장 (작업용, 호출자의 트랜잭션 안).
     * Writes imported scores as a whole-sheet save by {@code userId} (inside the caller's transaction): the file's
     * rows are laid over the sheet's values as they are NOW, read in this transaction, so a score a teacher saved
     * while the job was reading the file is kept (release review CX-2-01); the sheet version read here still guards
     * the write. Corrections are audited with {@code reason}. The database trigger still refuses a locked period.
     *
     * @param target  import target
     * @param entries the rows of the file (only those it changes)
     * @param userId  who imported
     * @param reason  audit reason (e.g. the job)
     */
    // req: API-SCO-05, BR-031, release review CX-2-01
    public void writeImport(ImportTarget target, List<Entry> entries, long userId, String reason) {
        ClassInfo cls = classInfo(target.classId());
        Period period = period(target.periodId(), cls);
        Subject subject = curriculumSubject(cls, target.subjectId());
        SheetHead head = sheetHead(cls, period, subject);
        Map<Long, Entry> sheet = new LinkedHashMap<>();
        if (head != null) {
            values(cls.yearId(), head.id()).forEach((enrollment, v) -> {
                if (target.enrollments().containsValue(enrollment)) {
                    sheet.put(enrollment, new Entry(enrollment, v.score(), v.absent()));
                }
            });
        }
        entries.forEach(e -> sheet.put(e.enrollmentId(), e));
        write(cls, period, subject, userId, reason, head == null ? null : head.version(), List.copyOf(sheet.values()),
                activeStudents(cls, period.end()));
    }

    /**
     * 행 검증 (DB 없음): 점수 또는 결시, 0..만점, 소수 자리, 중복.
     * Checks the rows without the database: a score or absent (not both, not neither), 0..max, at most
     * {@code decimals} decimals, each enrollment once. Shared with the Excel import (S4-T08).
     *
     * @param entries  rows
     * @param max      max score
     * @param decimals most decimals
     * @return problems in row order (empty = all fine)
     */
    // req: BR-031, BR-033, PM 2026-12-08 (2 decimals)
    public static List<RowProblem> check(List<Entry> entries, BigDecimal max, int decimals) {
        List<RowProblem> out = new ArrayList<>();
        Map<Long, Integer> seen = new HashMap<>();
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            String row = "scores[" + i + "]";
            if (seen.put(e.enrollmentId(), i) != null) {
                out.add(new RowProblem(i, ErrorCode.VALIDATION_FAILED,
                        FieldViolation.of(row + ".enrollmentId", FieldErrorCode.INVALID_VALUE)));
            } else if (e.isAbsent() && e.score() != null) {
                out.add(new RowProblem(i, ErrorCode.SCORE_WITH_ABSENT,
                        FieldViolation.of(row + ".score", FieldErrorCode.INVALID_VALUE)));
            } else if (!e.isAbsent() && e.score() == null) {
                out.add(new RowProblem(i, ErrorCode.SCORE_REQUIRED,
                        FieldViolation.of(row + ".score", FieldErrorCode.REQUIRED)));
            } else if (e.score() != null && e.score().signum() < 0) {
                out.add(new RowProblem(i, ErrorCode.SCORE_OUT_OF_RANGE,
                        new FieldViolation(row + ".score", FieldErrorCode.MIN_VALUE, Map.of("min", 0))));
            } else if (e.score() != null && e.score().compareTo(max) > 0) {
                out.add(new RowProblem(i, ErrorCode.SCORE_OUT_OF_RANGE,
                        new FieldViolation(row + ".score", FieldErrorCode.MAX_EXCEEDED,
                                Map.of("max", max.stripTrailingZeros().toPlainString()))));
            } else if (e.score() != null && e.score().stripTrailingZeros().scale() > decimals) {
                out.add(new RowProblem(i, ErrorCode.SCORE_TOO_MANY_DECIMALS,
                        FieldViolation.of(row + ".score", FieldErrorCode.INVALID_FORMAT)));
            }
        }
        return out;
    }

    // ---------------------------------------------------------------------------------------------
    // Overview and student (API-SCO-03 / 04)
    // ---------------------------------------------------------------------------------------------

    /**
     * 학급 완료 현황 (과목 × 학생, 쿼리 2개).
     * Completion overview of a class for a period: each curriculum subject with how many students have a score,
     * are absent or are missing — two queries.
     *
     * @param classId  class
     * @param periodId period
     * @return the overview
     */
    // req: API-SCO-03, FR-SCO-005
    @Transactional(readOnly = true)
    public Overview overview(long classId, long periodId) {
        ClassInfo cls = classInfo(classId);
        requireView(cls.schoolId());
        Period period = period(periodId, cls);
        int students = activeStudents(cls, period.end()).size();
        List<SubjectStatus> subjects = jdbc.sql("""
                        select cs.subject_id, s.code, s.name_kh, s.name_en, cs.max_score, cs.coefficient,
                               cs.is_counted_in_average, coalesce(x.entered, 0), coalesce(x.absent, 0),
                               coalesce(sh.updated_at, sh.entered_at)
                        from curriculum_subjects cs
                        join subjects s on s.id = cs.subject_id
                        left join score_sheets sh on sh.academic_year_id = ? and sh.class_id = ?
                             and sh.assessment_period_id = ? and sh.subject_id = cs.subject_id
                        left join (select sc.subject_id,
                                          sum(case when sc.is_absent then 0 else 1 end) as entered,
                                          sum(case when sc.is_absent then 1 else 0 end) as absent
                                   from scores sc
                                   join enrollments e on e.id = sc.enrollment_id and e.enrolled_on <= ?
                                        and (e.left_on is null or e.left_on >= ?)
                                   where sc.academic_year_id = ? and sc.class_id = ? and sc.assessment_period_id = ?
                                   group by sc.subject_id) x on x.subject_id = cs.subject_id
                        where cs.academic_year_id = ? and cs.grade_id = ? and cs.track_id is not distinct from ?
                        order by cs.sort_order, s.code""")
                .param(cls.yearId()).param(cls.id()).param(period.id())
                .param(period.end()).param(period.end())
                .param(cls.yearId()).param(cls.id()).param(period.id())
                .param(cls.yearId()).param(cls.gradeId()).param(cls.trackId())
                .query((rs, n) -> {
                    int entered = rs.getInt(8);
                    int absent = rs.getInt(9);
                    int missing = Math.max(0, students - entered - absent);
                    return new SubjectStatus(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                            rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBoolean(7), entered, absent, missing,
                            students > 0 && missing == 0,
                            rs.getTimestamp(10) == null ? null : rs.getTimestamp(10).toInstant().toString());
                })
                .list();
        return new Overview(String.valueOf(cls.id()), cls.name(), String.valueOf(period.id()),
                locks.isLocked(cls.schoolId(), period.id()), students, subjects,
                (int) subjects.stream().filter(SubjectStatus::complete).count());
    }

    /**
     * 학교 완료 현황: 학급별 학생 수, 과목 수, 완료 과목 수 (쿼리 1개).
     * Completion overview of a whole school for a period: per class its active students, curriculum subjects and
     * complete subjects — one query, whatever the number of classes (the director's screen at 10,000 schools).
     *
     * @param schoolId school
     * @param periodId period
     * @return the overview
     */
    // req: API-SCO-03b, FR-SCO-005, S4-T07
    @Transactional(readOnly = true)
    public SchoolOverview schoolOverview(long schoolId, long periodId) {
        requireView(schoolId);
        Period period = periodOf(periodId);
        List<ClassStatus> classes = jdbc.sql("""
                        with cls as (
                            select id, name, grade_id, track_id from classes
                            where school_id = ? and academic_year_id = ?),
                        active as (
                            select e.class_id, count(*) as n from enrollments e join cls on cls.id = e.class_id
                            where e.enrolled_on <= ? and (e.left_on is null or e.left_on >= ?)
                            group by e.class_id),
                        cur as (
                            select cls.id as class_id, cs.subject_id from cls
                            join curriculum_subjects cs on cs.academic_year_id = ? and cs.grade_id = cls.grade_id
                                 and cs.track_id is not distinct from cls.track_id),
                        done as (
                            select sc.class_id, sc.subject_id, count(*) as n from scores sc
                            join enrollments e on e.id = sc.enrollment_id and e.enrolled_on <= ?
                                 and (e.left_on is null or e.left_on >= ?)
                            where sc.academic_year_id = ? and sc.assessment_period_id = ?
                              and sc.class_id in (select id from cls)
                            group by sc.class_id, sc.subject_id)
                        select cls.id, cls.name, cls.grade_id, coalesce(a.n, 0),
                               count(cur.subject_id),
                               count(cur.subject_id) filter (where coalesce(a.n, 0) > 0 and coalesce(d.n, 0) >= a.n)
                        from cls
                        left join active a on a.class_id = cls.id
                        left join cur on cur.class_id = cls.id
                        left join done d on d.class_id = cur.class_id and d.subject_id = cur.subject_id
                        group by cls.id, cls.name, cls.grade_id, a.n
                        order by cls.grade_id, cls.name""")
                .param(schoolId).param(period.yearId())
                .param(period.end()).param(period.end())
                .param(period.yearId())
                .param(period.end()).param(period.end())
                .param(period.yearId()).param(period.id())
                .query((rs, n) -> {
                    int students = rs.getInt(4);
                    int subjects = rs.getInt(5);
                    int complete = rs.getInt(6);
                    return new ClassStatus(rs.getString(1), rs.getString(2), rs.getInt(3), students, subjects,
                            complete, students > 0 && subjects > 0 && complete == subjects);
                })
                .list();
        return new SchoolOverview(String.valueOf(schoolId), String.valueOf(period.id()),
                locks.isLocked(schoolId, period.id()), classes,
                (int) classes.stream().filter(ClassStatus::complete).count());
    }

    /**
     * 학생의 학년도 성적 전체.
     * All scores of a student in a year, by period then subject.
     *
     * @param studentId student
     * @param yearId    year
     * @return the scores
     */
    // req: API-SCO-04
    @Transactional(readOnly = true)
    public StudentScores student(long studentId, long yearId) {
        long schoolId = jdbc.sql("select school_id from students where id = ?").param(studentId).query(Long.class)
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        requireView(schoolId);
        List<StudentScore> scores = jdbc.sql("""
                        select p.id, p.name_kh, p.name_en, su.id, su.code, su.name_kh, su.name_en, sc.score,
                               sc.is_absent, cs.max_score, c.name
                        from enrollments e
                        join scores sc on sc.academic_year_id = ? and sc.enrollment_id = e.id
                        join assessment_periods p on p.id = sc.assessment_period_id
                        join subjects su on su.id = sc.subject_id
                        join classes c on c.id = sc.class_id
                        left join curriculum_subjects cs on cs.academic_year_id = sc.academic_year_id
                             and cs.grade_id = c.grade_id and cs.track_id is not distinct from c.track_id
                             and cs.subject_id = sc.subject_id
                        where e.student_id = ?
                        order by p.sort_order, p.id, cs.sort_order, su.code""")
                .param(yearId).param(studentId)
                .query((rs, n) -> new StudentScore(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getBigDecimal(8),
                        rs.getBoolean(9), rs.getBigDecimal(10), rs.getString(11)))
                .list();
        return new StudentScores(String.valueOf(studentId), String.valueOf(yearId), scores);
    }

    // ------------------------------------------------------------------------------------------------

    private void write(ClassInfo cls, Period period, Subject subject, long userId, String reason, Integer version,
            List<Entry> entries, Map<Long, String> onSheet) {
        SheetHead head = sheetHead(cls, period, subject);
        long sheetId;
        if (head == null) {
            GeneratedKeyHolder keys = new GeneratedKeyHolder();
            try {
                jdbc.sql("""
                                insert into score_sheets (academic_year_id, class_id, school_id, assessment_period_id,
                                                          subject_id, entered_by)
                                values (?, ?, ?, ?, ?, ?)""")
                        .param(cls.yearId()).param(cls.id()).param(cls.schoolId()).param(period.id())
                        .param(subject.id()).param(userId)
                        .update(keys, "id");
            } catch (DuplicateKeyException e) {
                // someone saved the same sheet a moment ago: reload and decide
                throw new ApiException(ErrorCode.VERSION_CONFLICT);
            }
            sheetId = keys.getKeyAs(Number.class).longValue();
        } else {
            if (version == null || version != head.version()) {
                throw new ApiException(ErrorCode.VERSION_CONFLICT);
            }
            int rows = jdbc.sql("""
                            update score_sheets set version = version + 1, updated_by = ?, updated_at = current_timestamp
                            where academic_year_id = ? and id = ? and version = ?""")
                    .param(userId).param(cls.yearId()).param(head.id()).param(version).update();
            if (rows == 0) {
                throw new ApiException(ErrorCode.VERSION_CONFLICT);
            }
            sheetId = head.id();
        }
        Map<Long, Value> before = values(cls.yearId(), sheetId);
        Map<Long, Value> after = new TreeMap<>();
        for (Entry e : entries) {
            after.put(e.enrollmentId(), new Value(e.isAbsent() ? null : e.score(), e.isAbsent()));
        }
        // Only the rows that change are written, each kind as one JDBC batch (one round trip for a whole class;
        // S4-T09 load test: one statement per row did not keep up at the month-end peak).
        List<Object[]> inserts = new ArrayList<>();
        List<Object[]> updates = new ArrayList<>();
        List<Object[]> deletes = new ArrayList<>();
        for (Map.Entry<Long, Value> e : after.entrySet()) {
            Value old = before.get(e.getKey());
            Value now = e.getValue();
            if (old == null) {
                inserts.add(new Object[] {cls.yearId(), sheetId, cls.schoolId(), cls.id(), e.getKey(), period.id(),
                    subject.id(), now.score(), now.absent()});
            } else if (!same(old, now)) {
                updates.add(new Object[] {now.score(), now.absent(), cls.yearId(), sheetId, e.getKey()});
            }
        }
        for (Long enrollment : before.keySet()) {
            // students of the sheet not sent lose their score; scores of students no longer on it are kept
            if (!after.containsKey(enrollment) && onSheet.containsKey(enrollment)) {
                deletes.add(new Object[] {cls.yearId(), sheetId, enrollment});
            }
        }
        if (!inserts.isEmpty()) {
            batch.batchUpdate("""
                    insert into scores (academic_year_id, score_sheet_id, school_id, class_id, enrollment_id,
                                        assessment_period_id, subject_id, score, is_absent)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?)""", inserts);
        }
        if (!updates.isEmpty()) {
            batch.batchUpdate("""
                    update scores set score = ?, is_absent = ?
                    where academic_year_id = ? and score_sheet_id = ? and enrollment_id = ?""", updates);
        }
        if (!deletes.isEmpty()) {
            batch.batchUpdate("delete from scores where academic_year_id = ? and score_sheet_id = ? and enrollment_id = ?",
                    deletes);
        }
        if (head != null) {
            Map<Long, Value> saved = values(cls.yearId(), sheetId);
            List<String> old = new ArrayList<>();
            List<String> now = new ArrayList<>();
            for (Long k : union(before, saved)) {
                if (!same(before.get(k), saved.get(k))) {
                    old.add(k + ":" + text(before.get(k)));
                    now.add(k + ":" + text(saved.get(k)));
                }
            }
            if (!now.isEmpty()) {
                // BR-031: corrections are audited with before / after; the first entry is not
                Map<String, Object> keys = new LinkedHashMap<>();
                keys.put("periodId", period.id());
                keys.put("subjectId", subject.id());
                Map<String, Object> o = new LinkedHashMap<>(keys);
                o.put("scores", old);
                Map<String, Object> a = new LinkedHashMap<>(keys);
                a.put("scores", now);
                audit.record(new AuditEntry("UPDATE", "score_sheets", sheetId, cls.schoolId(), o, a, reason));
            }
        }
    }

    private Sheet buildSheet(ClassInfo cls, Period period, Subject subject) {
        SheetHead head = sheetHead(cls, period, subject);
        List<SheetRow> rows = jdbc.sql("""
                        select e.id, s.id, s.student_code, s.name_kh, s.name_latin, s.gender, sc.score, sc.is_absent
                        from enrollments e
                        join students s on s.id = e.student_id
                        left join scores sc on sc.academic_year_id = ? and sc.enrollment_id = e.id
                             and sc.assessment_period_id = ? and sc.subject_id = ?
                        where e.class_id = ? and e.enrolled_on <= ? and (e.left_on is null or e.left_on >= ?)
                        order by s.name_kh, s.id""")
                .param(cls.yearId()).param(period.id()).param(subject.id())
                .param(cls.id()).param(period.end()).param(period.end())
                .query((rs, n) -> new SheetRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getBigDecimal(7), rs.getBoolean(8)))
                .list();
        CurrentUser user = CurrentUsers.require();
        boolean locked = locks.isLocked(cls.schoolId(), period.id());
        String refused = user.has(ENTER) || user.has(APPROVE) ? whyNotEditable(cls, period, subject, user)
                : ErrorCode.FORBIDDEN.name();
        int absent = (int) rows.stream().filter(SheetRow::isAbsent).count();
        int entered = (int) rows.stream().filter(r -> r.score() != null).count();
        return new Sheet(String.valueOf(cls.id()), cls.name(), cls.gradeId(), String.valueOf(period.id()),
                period.nameKh(), period.nameEn(), String.valueOf(subject.id()), subject.code(), subject.nameKh(),
                subject.nameEn(), subject.max(), decimals(), locked, head == null ? null : head.version(),
                head == null ? null : head.enteredAt(), head == null ? null : head.updatedAt(), refused == null,
                refused, rows, entered, absent);
    }

    /**
     * 저장 불가 사유 (가능하면 null): 잠금, 담당 과목.
     * Why the caller may not save the sheet now, or {@code null}: the lock (BR-034), then the assignment
     * (BR-032) — {@code SCORE_APPROVE} for the school, or {@code SCORE_ENTER} and teaching the subject in the
     * class (or being its homeroom teacher).
     */
    private String whyNotEditable(ClassInfo cls, Period period, Subject subject, CurrentUser user) {
        if (locks.isLocked(cls.schoolId(), period.id())) {
            return ErrorCode.PERIOD_LOCKED.name();
        }
        if (inScope(APPROVE, cls.schoolId())) {
            return null;
        }
        if (inScope(ENTER, cls.schoolId()) && teaches(cls.id(), subject.id(), user.userId())) {
            return null;
        }
        return ErrorCode.NOT_ASSIGNED_TO_SUBJECT.name();
    }

    private ApiException refusal(String code, Period period, Subject subject) {
        ErrorCode error = ErrorCode.valueOf(code);
        boolean khmer = khmer();
        return switch (error) {
            case PERIOD_LOCKED -> new ApiException(error, Map.of("period", khmer ? period.nameKh() : period.nameEn()));
            case NOT_ASSIGNED_TO_SUBJECT -> new ApiException(error,
                    Map.of("subject", khmer ? subject.nameKh() : subject.nameEn()));
            default -> new ApiException(error);
        };
    }

    private Map<String, Object> rowArgs(ErrorCode code, Subject subject, int decimals) {
        return switch (code) {
            case SCORE_OUT_OF_RANGE -> Map.of("subject", khmer() ? subject.nameKh() : subject.nameEn(),
                    "max", subject.max().stripTrailingZeros().toPlainString());
            case SCORE_TOO_MANY_DECIMALS -> Map.of("n", decimals);
            default -> Map.of();
        };
    }

    private static boolean khmer() {
        return "km".equals(LocaleContextHolder.getLocale().getLanguage());
    }

    /** Teacher of this subject in the class, or its homeroom teacher (BR-032), through the user's staff record. */
    private boolean teaches(long classId, long subjectId, long userId) {
        return jdbc.sql("""
                        select count(*) from staff st
                        where st.user_id = ?
                          and (exists (select 1 from classes c where c.id = ? and c.homeroom_staff_id = st.id)
                               or exists (select 1 from teaching_assignments t where t.class_id = ? and t.subject_id = ?
                                          and t.staff_id = st.id))""")
                .param(userId).param(classId).param(classId).param(subjectId).query(Integer.class).single() > 0;
    }

    private boolean inScope(String permission, long schoolId) {
        if (!CurrentUsers.require().has(permission)) {
            return false;
        }
        try {
            guard.requireSchool(permission, schoolId);
            return true;
        } catch (ApiException e) {
            return false;
        }
    }

    /** SCORE_ENTER or SCORE_APPROVE, with the school inside the scope (404 outside, 403 without either). */
    private CurrentUser requireEnter(long schoolId) {
        CurrentUser user = CurrentUsers.require();
        if (user.has(APPROVE) && inScope(APPROVE, schoolId)) {
            return user;
        }
        guard.requireSchool(user.has(ENTER) ? ENTER : APPROVE, schoolId);
        return user;
    }

    /** RESULT_VIEW, SCORE_ENTER or SCORE_APPROVE for the school (404 outside the scope). */
    private void requireView(long schoolId) {
        CurrentUser user = CurrentUsers.require();
        for (String p : List.of(VIEW, APPROVE, ENTER)) {
            if (user.has(p) && inScope(p, schoolId)) {
                return;
            }
        }
        guard.requireSchool(user.has(VIEW) ? VIEW : user.has(APPROVE) ? APPROVE : ENTER, schoolId);
    }

    private ClassInfo classInfo(long classId) {
        return jdbc.sql("select id, school_id, academic_year_id, grade_id, track_id, name from classes where id = ?")
                .param(classId)
                .query((rs, n) -> new ClassInfo(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getInt(4),
                        (Integer) rs.getObject(5, Integer.class), rs.getString(6)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    /** The period with its last day; a period of another year than the class's is refused (PERIOD_WRONG_YEAR). */
    private Period period(long periodId, ClassInfo cls) {
        Period p = periodOf(periodId);
        if (p.yearId() != cls.yearId()) {
            throw new ApiException(ErrorCode.PERIOD_WRONG_YEAR);
        }
        return p;
    }

    private Period periodOf(long periodId) {
        return jdbc.sql("""
                        select p.id, p.academic_year_id, p.name_kh, p.name_en, p.period_type, p.period_month,
                               se.start_date, se.end_date
                        from assessment_periods p join semesters se on se.id = p.semester_id where p.id = ?""")
                .param(periodId)
                .query((rs, n) -> new Period(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        periodEnd(rs.getString(5), (Integer) rs.getObject(6, Integer.class),
                                rs.getDate(7).toLocalDate(), rs.getDate(8).toLocalDate())))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    /**
     * 기간의 마지막 날: 월례 시험은 그 달 말일(학기 안), 학기 시험은 학기 말일.
     * Last day of a period: a monthly test ends with its month (inside the semester), an exam with the semester.
     *
     * @param type  MONTHLY_TEST or SEMESTER_EXAM
     * @param month month of a monthly test
     * @param start semester start
     * @param end   semester end
     * @return the last day
     */
    static LocalDate periodEnd(String type, Integer month, LocalDate start, LocalDate end) {
        if (!"MONTHLY_TEST".equals(type) || month == null) {
            return end;
        }
        YearMonth ym = YearMonth.of(start.getYear(), month);
        if (ym.isBefore(YearMonth.from(start))) {
            ym = ym.plusYears(1);
        }
        LocalDate last = ym.atEndOfMonth();
        return last.isAfter(end) ? end : last;
    }

    /** The subject with its max score in the class's curriculum (SUBJECT_NOT_IN_CURRICULUM when not taught). */
    private Subject curriculumSubject(ClassInfo cls, long subjectId) {
        String[] names = jdbc.sql("select code, name_kh, name_en from subjects where id = ?").param(subjectId)
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)})
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        BigDecimal max = jdbc.sql("""
                        select max_score from curriculum_subjects
                        where academic_year_id = ? and grade_id = ? and track_id is not distinct from ? and subject_id = ?""")
                .param(cls.yearId()).param(cls.gradeId()).param(cls.trackId()).param(subjectId)
                .query(BigDecimal.class).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.SUBJECT_NOT_IN_CURRICULUM,
                        Map.of("subject", khmer() ? names[1] : names[2], "grade", cls.gradeId())));
        return new Subject(subjectId, names[0], names[1], names[2], max);
    }

    private int decimals() {
        return jdbc.sql("select setting_value from system_settings where setting_key = 'score_decimals'")
                .query(String.class).optional().map(String::strip).map(Integer::parseInt).orElse(DEFAULT_DECIMALS);
    }

    private SheetHead sheetHead(ClassInfo cls, Period period, Subject subject) {
        return jdbc.sql("""
                        select id, version, entered_at, updated_at from score_sheets
                        where academic_year_id = ? and class_id = ? and assessment_period_id = ? and subject_id = ?""")
                .param(cls.yearId()).param(cls.id()).param(period.id()).param(subject.id())
                .query((rs, n) -> new SheetHead(rs.getLong(1), rs.getInt(2), rs.getTimestamp(3).toInstant().toString(),
                        rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant().toString()))
                .optional().orElse(null);
    }

    /** Students on the sheet: enrolled in the class by the period's last day and not left before it. */
    private Map<Long, String> activeStudents(ClassInfo cls, LocalDate end) {
        Map<Long, String> names = new HashMap<>();
        jdbc.sql("""
                        select e.id, s.name_kh from enrollments e join students s on s.id = e.student_id
                        where e.class_id = ? and e.enrolled_on <= ? and (e.left_on is null or e.left_on >= ?)""")
                .param(cls.id()).param(end).param(end)
                .query((rs, n) -> names.put(rs.getLong(1), rs.getString(2)))
                .list();
        return names;
    }

    private Map<Long, Value> values(long yearId, long sheetId) {
        Map<Long, Value> m = new TreeMap<>();
        jdbc.sql("select enrollment_id, score, is_absent from scores where academic_year_id = ? and score_sheet_id = ?")
                .param(yearId).param(sheetId)
                .query((rs, n) -> m.put(rs.getLong(1), new Value(rs.getBigDecimal(2), rs.getBoolean(3))))
                .list();
        return m;
    }

    /**
     * 데이터베이스 잠금 트리거(V70) 오류인지 — 배치 오류의 다음 예외까지 확인.
     * Whether a database error is the locked-period trigger (V70). The whole cause chain is searched, including
     * {@link SQLException#getNextException()}: in a JDBC batch the server's message is on the next exception.
     *
     * @param error the error
     * @return {@code true} when the trigger refused the write
     */
    // req: BR-034, S4-T09 (batched row writes)
    public static boolean lockedByDatabase(Throwable error) {
        int depth = 0;   // a cause chain can loop; 20 levels is far more than any driver wraps
        for (Throwable t = error; t != null && depth++ < 20; t = t.getCause()) {
            if (String.valueOf(t.getMessage()).contains("PERIOD_LOCKED")) {
                return true;
            }
            if (t instanceof SQLException sql) {
                for (SQLException next = sql.getNextException(); next != null; next = next.getNextException()) {
                    if (String.valueOf(next.getMessage()).contains("PERIOD_LOCKED")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean same(Value a, Value b) {
        if (a == null || b == null) {
            return a == b;
        }
        return a.absent() == b.absent() && (a.score() == null ? b.score() == null
                : b.score() != null && a.score().compareTo(b.score()) == 0);
    }

    private static List<Long> union(Map<Long, Value> a, Map<Long, Value> b) {
        TreeMap<Long, Boolean> keys = new TreeMap<>();
        a.keySet().forEach(k -> keys.put(k, true));
        b.keySet().forEach(k -> keys.put(k, true));
        return new ArrayList<>(keys.keySet());
    }

    private static String text(Value v) {
        if (v == null) {
            return "-";
        }
        return v.absent() ? "ABSENT" : Objects.toString(v.score() == null ? null : v.score().toPlainString());
    }
}
