package kh.sms.exam.application;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.scores.application.ReportBookService;
import kh.sms.shared.db.DatabaseKind;
import kh.sms.shared.db.SystemReads;
import kh.sms.shared.db.SystemWrites;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 국가시험 (9·12학년) 결과: 학교가 공식 발표 명단에서 입력·가져오기, 학생별 결과, 학교 합격자 명단.
 * Grade 9 and Grade 12 national exam results, entered or imported by the school from the official published
 * results (BR-041: no connection to the ministry). A row is matched to the student <em>by student code at this
 * school</em>; a code that does not match is reported, never guessed. The result stays with the school it was sat
 * from (its pass list keeps it after the student moves on) and follows the student into the history and to the
 * family (FR-RES-006).
 */
// req: FR-RES-006, BR-041, API-NEX-01..03, S7-T06
@Service
public class NationalExamService {

    /** Entering results: the school's record keepers (BR-041: "entered or imported by the school"). */
    static final String EDIT = "STUDENT_EDIT";
    static final String VIEW = "RESULT_VIEW";

    /** Exam types. */
    public static final Set<String> TYPES = Set.of("GRADE_9", "GRADE_12");

    /** Overall and subject grades (F = failed). */
    public static final Set<String> GRADES = Set.of("A", "B", "C", "D", "E", "F");

    private static final int MAX_SUBJECTS = 20;

    /**
     * 시험 결과.
     * One national exam result.
     *
     * @param examResultId    result
     * @param studentId       student
     * @param studentCode     student code
     * @param nameKh          student name (Khmer)
     * @param nameLatin       student name (Latin)
     * @param gender          M / F
     * @param academicYearId  year
     * @param academicYear    year name
     * @param schoolId        school the exam was sat from
     * @param schoolName      its name
     * @param examType        GRADE_9 or GRADE_12
     * @param candidateNumber candidate number
     * @param trackId         Grade 12 track
     * @param totalScore      total
     * @param overallGrade    A–F
     * @param passed          passed
     * @param subjectGrades   subject code → grade
     * @param version         version for edits
     */
    public record ExamResult(String examResultId, String studentId, String studentCode, String nameKh,
            String nameLatin, String gender, String academicYearId, String academicYear, String schoolId,
            String schoolName, String examType, String candidateNumber, Integer trackId, String totalScore,
            String overallGrade, boolean passed, Map<String, String> subjectGrades, int version) {
    }

    /**
     * 합격자 명단.
     * A school's list for one year and exam, with the counts.
     *
     * @param sat     students who sat
     * @param passed  students who passed
     * @param female  female students who sat
     * @param results results, by candidate number then code
     */
    public record PassList(int sat, int passed, int female, List<ExamResult> results) {
    }

    /**
     * 입력.
     * Input for one result.
     *
     * @param studentCode     student code (at this school)
     * @param academicYearId  year
     * @param examType        GRADE_9 or GRADE_12
     * @param candidateNumber candidate number
     * @param trackId         Grade 12 track
     * @param totalScore      total
     * @param overallGrade    A–F
     * @param passed          passed (default: grade is not F)
     * @param subjectGrades   subject code → grade
     * @param version         version (edits only)
     */
    public record ExamInput(String studentCode, Long academicYearId, String examType, String candidateNumber,
            Integer trackId, BigDecimal totalScore, String overallGrade, Boolean passed,
            Map<String, String> subjectGrades, Integer version) {
    }

    /** A checked row, ready to write. */
    record Checked(long studentId, long academicYearId, String examType, String candidateNumber, Integer trackId,
            BigDecimal totalScore, String overallGrade, boolean passed, String subjectGrades) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final SystemReads systemReads;
    private final SystemWrites systemWrites;
    private final ReportBookService books;
    private final DatabaseKind database;
    private final JsonMapper json;
    private final TransactionTemplate userTx;
    private final Clock clock;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc         JDBC client
     * @param guard        access guard
     * @param audit        audit log
     * @param systemReads  system-scope reads
     * @param systemWrites system-scope writes (after the check)
     * @param books        family check
     * @param database     database kind (JSON parameter)
     * @param json         JSON mapper
     * @param transactions transaction manager
     * @param clock        clock
     */
    public NationalExamService(JdbcClient jdbc, AccessGuard guard, AuditService audit, SystemReads systemReads,
            SystemWrites systemWrites,
            ReportBookService books, DatabaseKind database, JsonMapper json, PlatformTransactionManager transactions,
            Clock clock) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.systemReads = systemReads;
        this.systemWrites = systemWrites;
        this.books = books;
        this.database = database;
        this.json = json;
        this.userTx = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------------ reads

    /**
     * 학생의 결과 (현재 학교의 RESULT_VIEW, 또는 가족).
     * A student's results: staff with RESULT_VIEW for the student's current school, or the student's family.
     *
     * @param studentId student
     * @return results, oldest first
     */
    // req: API-NEX-02, FR-RES-006
    public List<ExamResult> forStudent(long studentId) {
        userTx.executeWithoutResult(s -> {
            if (CurrentUsers.require().hasRole("PARENT") || CurrentUsers.require().hasRole("STUDENT")) {
                if (!books.isFamilyOf(studentId)) {
                    throw new ApiException(ErrorCode.NOT_FOUND);
                }
                return;
            }
            long school = jdbc.sql("select school_id from students where id = ?").param(studentId)
                    .query(Long.class).optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
            guard.requireSchool(VIEW, school);
        });
        // the exam may have been sat from an earlier school: read with system scope after the check (ADR-011 #8)
        return systemReads.read(() -> select("n.student_id = ?", "ay.start_date, n.exam_type", studentId));
    }

    /**
     * 학교 명단 (학교의 RESULT_VIEW).
     * A school's list for one year and exam, students who have moved on included.
     *
     * @param schoolId       school
     * @param academicYearId year
     * @param examType       GRADE_9 or GRADE_12
     * @return the list with its counts
     */
    // req: API-NEX-03
    public PassList passList(long schoolId, long academicYearId, String examType) {
        if (!TYPES.contains(examType)) {
            throw invalid("examType", FieldErrorCode.INVALID_VALUE);
        }
        userTx.executeWithoutResult(s -> guard.requireSchool(VIEW, schoolId));
        List<ExamResult> results = systemReads.read(() -> select(
                "n.school_id = ? and n.academic_year_id = ? and n.exam_type = ?",
                "n.candidate_number, s.student_code", schoolId, academicYearId, examType));
        int passed = (int) results.stream().filter(ExamResult::passed).count();
        int female = (int) results.stream().filter(r -> "F".equals(r.gender())).count();
        return new PassList(results.size(), passed, female, results);
    }

    private List<ExamResult> select(String where, String order, Object... params) {
        var spec = jdbc.sql("""
                select n.id, n.student_id, s.student_code, s.name_kh, s.name_latin, s.gender, n.academic_year_id,
                       ay.name, n.school_id, sc.name_kh, n.exam_type, n.candidate_number, n.track_id, n.total_score,
                       n.overall_grade, n.passed, n.subject_grades, n.version
                from national_exam_results n
                join students s on s.id = n.student_id
                join academic_years ay on ay.id = n.academic_year_id
                join schools sc on sc.id = n.school_id
                where %s
                order by %s""".formatted(where, order));
        for (Object p : params) {
            spec = spec.param(p);
        }
        return spec.query(this::row).list();
    }

    private ExamResult row(ResultSet rs, int n) throws SQLException {
        int track = rs.getInt(13);
        Integer trackId = rs.wasNull() ? null : track;
        BigDecimal total = rs.getBigDecimal(14);
        String subjects = rs.getString(17);
        Map<String, String> grades = subjects == null ? Map.of()
                : json.readValue(subjects, new TypeReference<TreeMap<String, String>>() { });
        return new ExamResult(String.valueOf(rs.getLong(1)), String.valueOf(rs.getLong(2)), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), String.valueOf(rs.getLong(7)), rs.getString(8),
                String.valueOf(rs.getLong(9)), rs.getString(10), rs.getString(11), rs.getString(12), trackId,
                total == null ? null : total.stripTrailingZeros().toPlainString(), rs.getString(15).strip(),
                rs.getBoolean(16), grades, rs.getInt(18));
    }

    // ------------------------------------------------------------------------------------------------ writes

    /**
     * 결과 입력 (학교의 STUDENT_EDIT).
     * Enters one result for a student of the school ({@code 409 NATIONAL_EXAM_EXISTS} when the student already
     * has that year's exam; edit it instead).
     *
     * @param schoolId school the exam was sat from
     * @param input    result
     * @return the result
     */
    // req: API-NEX-01 (one by one), BR-041
    public ExamResult add(long schoolId, ExamInput input) {
        Long id = userTx.execute(s -> {
            guard.requireSchool(EDIT, schoolId);
            List<FieldViolation> problems = new ArrayList<>();
            Long studentId = studentAt(schoolId, input.studentCode());
            if (studentId == null) {
                if (input.studentCode() == null || input.studentCode().isBlank()) {
                    problems.add(FieldViolation.of("studentCode", FieldErrorCode.REQUIRED));
                } else {
                    throw new ApiException(ErrorCode.STUDENT_CODE_NOT_FOUND, Map.of("value", input.studentCode()),
                            List.of(), Map.of());
                }
            }
            Checked c = check(studentId == null ? 0 : studentId, input, problems, false);
            try {
                return insert(schoolId, c);
            } catch (DuplicateKeyException e) {
                throw new ApiException(ErrorCode.NATIONAL_EXAM_EXISTS);
            }
        });
        return one(id);
    }

    /**
     * 결과 수정 (시험을 본 학교의 STUDENT_EDIT, 버전 확인).
     * Edits a result (STUDENT_EDIT for the school it was sat from; optimistic version). The student, year and
     * exam stay.
     *
     * @param examResultId result
     * @param input        result with the version the client saw
     * @return the result
     */
    // req: API-NEX-01, BR-041
    public ExamResult update(long examResultId, ExamInput input) {
        long userId = CurrentUsers.require().userId();
        Object[] checked = userTx.execute(s -> {
            Object[] found = jdbc.sql("""
                            select school_id, student_id, academic_year_id, exam_type
                            from national_exam_results where id = ?""")
                    .param(examResultId)
                    .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4)})
                    .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
            long schoolId = (Long) found[0];
            guard.requireSchool(EDIT, schoolId);
            ExamInput same = new ExamInput(null, (Long) found[2], (String) found[3], input.candidateNumber(),
                    input.trackId(), input.totalScore(), input.overallGrade(), input.passed(), input.subjectGrades(),
                    input.version());
            return new Object[] {schoolId, check((Long) found[1], same, new ArrayList<>(), true)};
        });
        long schoolId = (Long) checked[0];
        Checked c = (Checked) checked[1];
        // the student may have moved on (outside the caller's scope): write with system scope after the check
        systemWrites.write(() -> {
            int n = jdbc.sql("""
                            update national_exam_results
                            set candidate_number = ?, track_id = ?, total_score = ?, overall_grade = ?, passed = ?,
                                subject_grades = %s, updated_by = ?, updated_at = ?, version = version + 1
                            where id = ? and version = ?""".formatted(database.jsonParam()))
                    .param(c.candidateNumber()).param(c.trackId()).param(c.totalScore()).param(c.overallGrade())
                    .param(c.passed()).param(c.subjectGrades()).param(userId)
                    .param(Timestamp.from(clock.instant())).param(examResultId).param(input.version())
                    .update();
            if (n == 0) {
                throw new ApiException(ErrorCode.VERSION_CONFLICT);
            }
            audit.record(new AuditEntry("UPDATE", "national_exam_results", examResultId, schoolId, null, data(c),
                    null));
            return n;
        });
        return one(examResultId);
    }

    private ExamResult one(long id) {
        return systemReads.read(() -> select("n.id = ?", "n.id", id)).stream().findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    /**
     * 학교의 학생 찾기 (학생 코드, 이 학교만).
     * The student with that code at the school, or {@code null} (never guessed from a name).
     *
     * @param schoolId school
     * @param code     student code (Khmer digits accepted)
     * @return the student
     */
    Long studentAt(long schoolId, String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return jdbc.sql("select id from students where upper(student_code) = upper(?) and school_id = ?")
                .param(KhmerDigits.toWestern(code).strip()).param(schoolId).query(Long.class).optional()
                .orElse(null);
    }

    /**
     * 다른 학교가 기록한 결과 여부.
     * Whether another school already recorded the student's result of that year and exam (an import must not
     * replace it or move it: S7-SEC-02).
     *
     * @param studentId      student
     * @param academicYearId year
     * @param examType       exam
     * @param schoolId       the importing school
     * @return whether such a result exists
     */
    // req: FR-EXAM-002, S7-SEC-02
    boolean recordedByAnotherSchool(long studentId, long academicYearId, String examType, long schoolId) {
        return jdbc.sql("""
                        select count(*) from national_exam_results
                        where student_id = ? and academic_year_id = ? and exam_type = ? and school_id <> ?""")
                .param(studentId).param(academicYearId).param(examType).param(schoolId)
                .query(Long.class).single() > 0;
    }

    /**
     * 입력 검사.
     * Checks a result; adds field problems and throws when there are any.
     */
    Checked check(long studentId, ExamInput input, List<FieldViolation> problems, boolean edit) {
        if (input.academicYearId() == null) {
            problems.add(FieldViolation.of("academicYearId", FieldErrorCode.REQUIRED));
        } else if (jdbc.sql("select count(*) from academic_years where id = ?").param(input.academicYearId())
                .query(Integer.class).single() == 0) {
            problems.add(FieldViolation.of("academicYearId", FieldErrorCode.INVALID_VALUE));
        }
        if (input.examType() == null) {
            problems.add(FieldViolation.of("examType", FieldErrorCode.REQUIRED));
        } else if (!TYPES.contains(input.examType())) {
            problems.add(FieldViolation.of("examType", FieldErrorCode.INVALID_VALUE));
        }
        String grade = input.overallGrade() == null ? null : input.overallGrade().strip().toUpperCase();
        if (grade == null || grade.isEmpty()) {
            problems.add(FieldViolation.of("overallGrade", FieldErrorCode.REQUIRED));
        } else if (!GRADES.contains(grade)) {
            problems.add(FieldViolation.of("overallGrade", FieldErrorCode.INVALID_VALUE));
        }
        if (input.trackId() != null && (!"GRADE_12".equals(input.examType())
                || jdbc.sql("select count(*) from tracks where id = ?").param(input.trackId()).query(Integer.class)
                        .single() == 0)) {
            problems.add(FieldViolation.of("trackId", FieldErrorCode.INVALID_VALUE));
        }
        if (input.totalScore() != null && (input.totalScore().signum() < 0 || input.totalScore().scale() > 2
                || input.totalScore().compareTo(BigDecimal.valueOf(1000)) > 0)) {
            problems.add(FieldViolation.of("totalScore", FieldErrorCode.INVALID_VALUE));
        }
        if (input.candidateNumber() != null && input.candidateNumber().strip().length() > 30) {
            problems.add(FieldViolation.of("candidateNumber", FieldErrorCode.TOO_LONG));
        }
        Map<String, String> subjects = new TreeMap<>();
        if (input.subjectGrades() != null) {
            if (input.subjectGrades().size() > MAX_SUBJECTS) {
                problems.add(FieldViolation.of("subjectGrades", FieldErrorCode.MAX_EXCEEDED));
            }
            for (Map.Entry<String, String> e : input.subjectGrades().entrySet()) {
                String g = e.getValue() == null ? "" : e.getValue().strip().toUpperCase();
                if (e.getKey() == null || e.getKey().isBlank() || e.getKey().length() > 30 || !GRADES.contains(g)) {
                    problems.add(FieldViolation.of("subjectGrades", FieldErrorCode.INVALID_VALUE));
                    break;
                }
                subjects.put(e.getKey().strip().toUpperCase(), g);
            }
        }
        if (edit && input.version() == null) {
            problems.add(FieldViolation.of("version", FieldErrorCode.REQUIRED));
        }
        if (!problems.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(), problems, Map.of());
        }
        boolean passed = input.passed() != null ? input.passed() : !"F".equals(grade);
        String candidate = input.candidateNumber() == null || input.candidateNumber().isBlank() ? null
                : KhmerDigits.toWestern(input.candidateNumber()).strip();
        return new Checked(studentId, input.academicYearId(), input.examType(), candidate, input.trackId(),
                input.totalScore(), grade, passed, subjects.isEmpty() ? null : json.writeValueAsString(subjects));
    }

    /**
     * 결과 저장.
     * Inserts a checked result and audits it.
     *
     * @return the new ID
     */
    long insert(long schoolId, Checked c) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        insert into national_exam_results (student_id, academic_year_id, school_id, exam_type,
                               candidate_number, track_id, total_score, overall_grade, passed, subject_grades, entered_by)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, %s, ?)""".formatted(database.jsonParam()))
                .param(c.studentId()).param(c.academicYearId()).param(schoolId).param(c.examType())
                .param(c.candidateNumber()).param(c.trackId()).param(c.totalScore()).param(c.overallGrade())
                .param(c.passed()).param(c.subjectGrades()).param(CurrentUsers.require().userId())
                .update(keys, "id");
        long id = keys.getKeyAs(Number.class).longValue();
        audit.record(new AuditEntry("INSERT", "national_exam_results", id, schoolId, null, data(c), null));
        return id;
    }

    /**
     * 가져오기의 교체 저장.
     * Replaces the student's result of that year and exam (imports: a file can run twice).
     *
     * @return whether a row was replaced
     */
    boolean replace(long schoolId, Checked c, long userId, String reason) {
        // only this school's own result is replaced; another school's was refused when the rows were checked
        Long existing = jdbc.sql("""
                        select id from national_exam_results
                        where student_id = ? and academic_year_id = ? and exam_type = ? and school_id = ?""")
                .param(c.studentId()).param(c.academicYearId()).param(c.examType()).param(schoolId)
                .query(Long.class).optional().orElse(null);
        if (existing == null) {
            GeneratedKeyHolder keys = new GeneratedKeyHolder();
            jdbc.sql("""
                            insert into national_exam_results (student_id, academic_year_id, school_id, exam_type,
                                   candidate_number, track_id, total_score, overall_grade, passed, subject_grades,
                                   entered_by)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?, %s, ?)""".formatted(database.jsonParam()))
                    .param(c.studentId()).param(c.academicYearId()).param(schoolId).param(c.examType())
                    .param(c.candidateNumber()).param(c.trackId()).param(c.totalScore()).param(c.overallGrade())
                    .param(c.passed()).param(c.subjectGrades()).param(userId)
                    .update(keys, "id");
            audit.record(new AuditEntry("INSERT", "national_exam_results", keys.getKeyAs(Number.class).longValue(),
                    schoolId, null, data(c), reason));
            return false;
        }
        jdbc.sql("""
                        update national_exam_results
                        set candidate_number = ?, track_id = ?, total_score = ?, overall_grade = ?,
                            passed = ?, subject_grades = %s, updated_by = ?, updated_at = ?, version = version + 1
                        where id = ?""".formatted(database.jsonParam()))
                .param(c.candidateNumber()).param(c.trackId()).param(c.totalScore())
                .param(c.overallGrade()).param(c.passed()).param(c.subjectGrades()).param(userId)
                .param(Timestamp.from(clock.instant())).param(existing)
                .update();
        audit.record(new AuditEntry("UPDATE", "national_exam_results", existing, schoolId, null, data(c), reason));
        return true;
    }

    private static Map<String, Object> data(Checked c) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("studentId", c.studentId());
        data.put("academicYearId", c.academicYearId());
        data.put("examType", c.examType());
        data.put("overallGrade", c.overallGrade());
        data.put("passed", c.passed());
        return data;
    }

    private static ApiException invalid(String field, FieldErrorCode code) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(), List.of(FieldViolation.of(field, code)),
                Map.of());
    }
}
