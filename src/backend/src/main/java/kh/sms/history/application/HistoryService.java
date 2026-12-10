package kh.sms.history.application;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.scores.application.ReportBookService;
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.db.SystemReads;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 학생 이력: 1학년부터의 연표, 이전 학년 기록, 증명서.
 * The student's history for life: one timeline from Grade 1 (years before the system, enrollments with the year
 * result, transfers, national exams, certificates), and the years before the system and certificates entered by
 * hand.
 *
 * <p>Access (ADR-011 #8): the caller must have {@code STUDENT_VIEW} for the student's <em>current</em> school —
 * another school reaches a student only through an accepted transfer. After that check the timeline is read with
 * system scope, because the earlier schools' enrollments are not in the caller's row-level scope. A family member
 * reads their own child's timeline without transfers (transfers are school business).
 */
// req: FR-STU-006, FR-STU-007, FR-TRF-005, BR-008, API-STU-11, API-TRF-05, API-TRF-07, S7-T05
@Service
public class HistoryService {

    static final String VIEW = "STUDENT_VIEW";
    static final String EDIT = "STUDENT_EDIT";

    /** Results of a year before the system. */
    public static final Set<String> RESULTS = Set.of("PROMOTED", "REPEAT", "GRADUATED", "DROPPED_OUT");

    /** Certificate types. */
    public static final Set<String> CERTIFICATE_TYPES = Set.of("PRIMARY_COMPLETION", "LOWER_SECONDARY_DIPLOMA",
            "UPPER_SECONDARY_DIPLOMA", "OTHER");

    /** Highest average accepted for a year before the system. */
    public static final BigDecimal MAX_AVERAGE = BigDecimal.valueOf(100);

    private static final Pattern YEAR = Pattern.compile("^(\\d{4})-(\\d{4})$");

    /**
     * 연표의 한 학년.
     * One school year of the timeline.
     *
     * @param source       PRIOR (entered by hand / imported) or ENROLLMENT (in the system)
     * @param sourceId     the prior record or the enrollment
     * @param academicYear e.g. 2024-2025
     * @param gradeId      grade 1–12
     * @param schoolId     school in the system, or {@code null}
     * @param schoolName   school name (Khmer) or the name typed for a school outside the system
     * @param className    class (enrollments)
     * @param status       enrollment status
     * @param result       year result
     * @param repeater     repeating the grade
     * @param average      year average
     */
    public record Year(String source, String sourceId, String academicYear, Integer gradeId, String schoolId,
            String schoolName, String className, String status, String result, boolean repeater, String average) {
    }

    /**
     * 전학 기록.
     * A transfer (waiting or accepted).
     *
     * @param transferId       transfer
     * @param transferType     type
     * @param status           REQUESTED or ACCEPTED
     * @param fromSchoolName   sending school
     * @param toSchoolName     receiving school
     * @param requestedOn      date requested (Cambodia)
     * @param decidedOn        date accepted
     * @param transferLetterNo official letter number
     */
    public record TransferEvent(String transferId, String transferType, String status, String fromSchoolName,
            String toSchoolName, String requestedOn, String decidedOn, String transferLetterNo) {
    }

    /**
     * 국가시험 결과.
     * A national exam result.
     *
     * @param examResultId    result
     * @param examType        GRADE_9 or GRADE_12
     * @param academicYear    year
     * @param schoolName      school the exam was sat from
     * @param passed          passed
     * @param overallGrade    A–F
     * @param totalScore      total
     * @param candidateNumber candidate number
     */
    public record ExamResult(String examResultId, String examType, String academicYear, String schoolName,
            boolean passed, String overallGrade, String totalScore, String candidateNumber) {
    }

    /**
     * 증명서.
     * A certificate or diploma.
     *
     * @param certificateId     certificate
     * @param certificateType   type
     * @param academicYear      year
     * @param schoolId          issuing school
     * @param schoolName        issuing school name
     * @param certificateNumber number
     * @param issuedOn          issue date
     * @param note              note
     * @param version           version for edits
     */
    public record Certificate(String certificateId, String certificateType, String academicYear, String schoolId,
            String schoolName, String certificateNumber, String issuedOn, String note, int version) {
    }

    /**
     * 연표.
     * The timeline: years oldest first (prior years and enrollments in one list, with their source), transfers,
     * national exams and certificates in date order.
     *
     * @param studentId     student
     * @param years         school years
     * @param transfers     transfers (empty for families)
     * @param nationalExams national exams
     * @param certificates  certificates
     */
    public record Timeline(String studentId, List<Year> years, List<TransferEvent> transfers,
            List<ExamResult> nationalExams, List<Certificate> certificates) {
    }

    /**
     * 이전 학년 기록.
     * A year before the system (or outside it).
     *
     * @param priorEducationId record
     * @param academicYear     e.g. 2014-2015
     * @param gradeId          grade
     * @param schoolId         school in the system
     * @param schoolName       school name
     * @param result           result
     * @param average          average
     * @param note             note
     * @param version          version for edits
     */
    public record PriorYear(String priorEducationId, String academicYear, int gradeId, String schoolId,
            String schoolName, String result, String average, String note, int version) {
    }

    /**
     * 이전 학년 입력.
     * Input for a year before the system.
     *
     * @param academicYear e.g. 2014-2015
     * @param gradeId      grade 1–12
     * @param schoolId     school in the system, or
     * @param schoolName   the name of a school outside it
     * @param result       PROMOTED, REPEAT, GRADUATED or DROPPED_OUT
     * @param average      0–100
     * @param note         note
     * @param version      version (edits only)
     */
    public record PriorYearInput(String academicYear, Integer gradeId, Long schoolId, String schoolName,
            String result, BigDecimal average, String note, Integer version) {
    }

    /**
     * 증명서 입력.
     * Input for a certificate.
     *
     * @param certificateType   type
     * @param academicYearId    year in the system, or
     * @param academicYear      a year before it (e.g. 2014-2015)
     * @param schoolId          issuing school
     * @param certificateNumber number
     * @param issuedOn          issue date
     * @param note              note
     * @param version           version (edits only)
     */
    public record CertificateInput(String certificateType, Long academicYearId, String academicYear, Long schoolId,
            String certificateNumber, LocalDate issuedOn, String note, Integer version) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final SystemReads systemReads;
    private final ReportBookService books;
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
     * @param books        family check
     * @param transactions transaction manager
     * @param clock        clock
     */
    public HistoryService(JdbcClient jdbc, AccessGuard guard, AuditService audit, SystemReads systemReads,
            ReportBookService books, PlatformTransactionManager transactions, Clock clock) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.systemReads = systemReads;
        this.books = books;
        this.userTx = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------------ timeline

    /**
     * 직원용 연표 (현재 학교의 STUDENT_VIEW).
     * The timeline for staff of the student's current school.
     *
     * @param studentId student
     * @return the timeline
     */
    // req: API-STU-11, FR-STU-006, BR-008
    public Timeline timeline(long studentId) {
        userTx.executeWithoutResult(s -> guard.requireSchool(VIEW, currentSchool(studentId)));
        return systemReads.read(() -> load(studentId, true));
    }

    /**
     * 가족용 연표 (전학 제외).
     * The timeline for the student's own family, without transfers.
     *
     * @param studentId student
     * @return the timeline
     */
    // req: FR-PAR-002 (history), FR-RES-006
    public Timeline familyTimeline(long studentId) {
        userTx.executeWithoutResult(s -> {
            if (!books.isFamilyOf(studentId)) {
                throw new ApiException(ErrorCode.NOT_FOUND);
            }
        });
        return systemReads.read(() -> load(studentId, false));
    }

    private Timeline load(long studentId, boolean withTransfers) {
        List<Year> years = jdbc.sql("""
                        select h.source, h.source_id, h.academic_year_name, h.grade_id, h.school_id,
                               coalesce(sc.name_kh, h.school_name_text), h.class_name, h.status, h.result,
                               h.is_repeater, h.average
                        from v_student_history h left join schools sc on sc.id = h.school_id
                        where h.student_id = ?
                        order by h.start_year, h.grade_id, h.source desc, h.source_id""")
                .param(studentId)
                .query((rs, n) -> new Year(rs.getString(1), String.valueOf(rs.getLong(2)), rs.getString(3),
                        intOrNull(rs, 4), idOrNull(rs, 5), rs.getString(6), rs.getString(7), rs.getString(8),
                        rs.getString(9), rs.getBoolean(10), plain(rs.getBigDecimal(11))))
                .list();
        List<TransferEvent> transfers = !withTransfers ? List.of() : jdbc.sql("""
                        select t.id, t.transfer_type, t.status, fs.name_kh, ts.name_kh, t.requested_at, t.decided_at,
                               t.transfer_letter_no
                        from student_transfers t
                        left join schools fs on fs.id = t.from_school_id
                        left join schools ts on ts.id = t.to_school_id
                        where t.student_id = ? and t.status in ('REQUESTED', 'ACCEPTED')
                        order by t.requested_at, t.id""")
                .param(studentId)
                .query((rs, n) -> new TransferEvent(String.valueOf(rs.getLong(1)), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), day(rs.getTimestamp(6)), day(rs.getTimestamp(7)),
                        rs.getString(8)))
                .list();
        List<ExamResult> exams = jdbc.sql("""
                        select n.id, n.exam_type, ay.name, sc.name_kh, n.passed, n.overall_grade, n.total_score,
                               n.candidate_number
                        from national_exam_results n
                        join academic_years ay on ay.id = n.academic_year_id
                        join schools sc on sc.id = n.school_id
                        where n.student_id = ?
                        order by ay.start_date, n.exam_type""")
                .param(studentId)
                .query((rs, n) -> new ExamResult(String.valueOf(rs.getLong(1)), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getBoolean(5), rs.getString(6), plain(rs.getBigDecimal(7)),
                        rs.getString(8)))
                .list();
        return new Timeline(String.valueOf(studentId), years, transfers, exams, certificates(studentId));
    }

    private List<Certificate> certificates(long studentId) {
        return jdbc.sql("""
                        select c.id, c.certificate_type, coalesce(ay.name, c.academic_year_name), c.school_id,
                               sc.name_kh, c.certificate_number, c.issued_on, c.note, c.version
                        from student_certificates c
                        left join academic_years ay on ay.id = c.academic_year_id
                        left join schools sc on sc.id = c.school_id
                        where c.student_id = ?
                        order by coalesce(ay.name, c.academic_year_name), c.id""")
                .param(studentId)
                .query((rs, n) -> new Certificate(String.valueOf(rs.getLong(1)), rs.getString(2), rs.getString(3),
                        idOrNull(rs, 4), rs.getString(5), rs.getString(6),
                        rs.getDate(7) == null ? null : rs.getDate(7).toLocalDate().toString(), rs.getString(8),
                        rs.getInt(9)))
                .list();
    }

    // ------------------------------------------------------------------------------------------------ prior years

    /**
     * 이전 학년 목록.
     * The student's years before the system, oldest first.
     *
     * @param studentId student
     * @return records
     */
    // req: API-TRF-07, FR-STU-007
    public List<PriorYear> priorYears(long studentId) {
        userTx.executeWithoutResult(s -> guard.requireSchool(VIEW, currentSchool(studentId)));
        // an earlier school's name is outside the caller's scope: read with system scope after the check
        return systemReads.read(() -> jdbc.sql("""
                            select p.id, p.academic_year_name, p.grade_id, p.school_id,
                                   coalesce(sc.name_kh, p.school_name_text), p.result, p.average, p.note, p.version
                            from prior_education_records p left join schools sc on sc.id = p.school_id
                            where p.student_id = ?
                            order by p.academic_year_name, p.grade_id""")
                    .param(studentId)
                    .query((rs, n) -> new PriorYear(String.valueOf(rs.getLong(1)), rs.getString(2), rs.getInt(3),
                            idOrNull(rs, 4), rs.getString(5), rs.getString(6), plain(rs.getBigDecimal(7)),
                            rs.getString(8), rs.getInt(9)))
                    .list());
    }

    /**
     * 이전 학년 추가 (현재 학교의 STUDENT_EDIT).
     * Adds a year before the system; one per year and grade ({@code 409 PRIOR_YEAR_EXISTS}).
     *
     * @param studentId student
     * @param input     the year
     * @return the record
     */
    // req: API-TRF-07, FR-STU-007
    public PriorYear addPriorYear(long studentId, PriorYearInput input) {
        Long id = userTx.execute(s -> {
            long school = currentSchool(studentId);
            guard.requireSchool(EDIT, school);
            checkPriorYear(input, false);
            GeneratedKeyHolder keys = new GeneratedKeyHolder();
            try {
                jdbc.sql("""
                                insert into prior_education_records (student_id, academic_year_name, grade_id, school_id,
                                       school_name_text, result, average, note, entered_by)
                                values (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                        .param(studentId).param(input.academicYear().strip()).param(input.gradeId())
                        .param(input.schoolId()).param(schoolText(input)).param(input.result())
                        .param(input.average()).param(blankToNull(input.note()))
                        .param(CurrentUsers.require().userId())
                        .update(keys, "id");
            } catch (DuplicateKeyException e) {
                throw new ApiException(ErrorCode.PRIOR_YEAR_EXISTS);
            }
            long recordId = keys.getKeyAs(Number.class).longValue();
            audit.record(new AuditEntry("INSERT", "prior_education_records", recordId, school, null,
                    priorData(input), null));
            return recordId;
        });
        return findPrior(studentId, id);
    }

    /**
     * 이전 학년 수정 (버전 확인).
     * Edits a year before the system (optimistic version).
     *
     * @param studentId student
     * @param recordId  record
     * @param input     the year with the version the client saw
     * @return the record
     */
    // req: API-TRF-07, FR-STU-007
    public PriorYear updatePriorYear(long studentId, long recordId, PriorYearInput input) {
        userTx.executeWithoutResult(s -> {
            long school = currentSchool(studentId);
            guard.requireSchool(EDIT, school);
            checkPriorYear(input, true);
            int n;
            try {
                n = jdbc.sql("""
                                update prior_education_records
                                set academic_year_name = ?, grade_id = ?, school_id = ?, school_name_text = ?, result = ?,
                                    average = ?, note = ?, updated_by = ?, updated_at = ?, version = version + 1
                                where id = ? and student_id = ? and version = ?""")
                        .param(input.academicYear().strip()).param(input.gradeId()).param(input.schoolId())
                        .param(schoolText(input)).param(input.result()).param(input.average())
                        .param(blankToNull(input.note())).param(CurrentUsers.require().userId())
                        .param(Timestamp.from(clock.instant()))
                        .param(recordId).param(studentId).param(input.version())
                        .update();
            } catch (DuplicateKeyException e) {
                throw new ApiException(ErrorCode.PRIOR_YEAR_EXISTS);
            }
            if (n == 0) {
                throw notFoundOrConflict("prior_education_records", recordId, studentId);
            }
            audit.record(new AuditEntry("UPDATE", "prior_education_records", recordId, school, null,
                    priorData(input), null));
        });
        return findPrior(studentId, recordId);
    }

    private PriorYear findPrior(long studentId, long id) {
        return priorYears(studentId).stream().filter(p -> p.priorEducationId().equals(String.valueOf(id)))
                .findFirst().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private void checkPriorYear(PriorYearInput input, boolean edit) {
        List<FieldViolation> problems = new ArrayList<>();
        if (input.academicYear() == null || input.academicYear().isBlank()) {
            problems.add(FieldViolation.of("academicYear", FieldErrorCode.REQUIRED));
        } else if (!validYear(input.academicYear().strip(), SchoolTime.today(clock))) {
            problems.add(FieldViolation.of("academicYear", FieldErrorCode.INVALID_FORMAT));
        }
        if (input.gradeId() == null) {
            problems.add(FieldViolation.of("gradeId", FieldErrorCode.REQUIRED));
        } else if (!gradeExists(input.gradeId())) {
            problems.add(FieldViolation.of("gradeId", FieldErrorCode.INVALID_VALUE));
        }
        if (input.schoolId() == null && (input.schoolName() == null || input.schoolName().isBlank())) {
            problems.add(FieldViolation.of("schoolName", FieldErrorCode.REQUIRED));
        } else if (input.schoolId() != null && !schoolExists(input.schoolId())) {
            problems.add(FieldViolation.of("schoolId", FieldErrorCode.INVALID_VALUE));
        } else if (input.schoolName() != null && input.schoolName().strip().length() > 200) {
            problems.add(FieldViolation.of("schoolName", FieldErrorCode.TOO_LONG));
        }
        if (input.result() != null && !RESULTS.contains(input.result())) {
            problems.add(FieldViolation.of("result", FieldErrorCode.INVALID_VALUE));
        }
        if (input.average() != null && (input.average().signum() < 0 || input.average().compareTo(MAX_AVERAGE) > 0)) {
            problems.add(FieldViolation.of("average", FieldErrorCode.INVALID_VALUE));
        }
        if (input.note() != null && input.note().length() > 300) {
            problems.add(FieldViolation.of("note", FieldErrorCode.TOO_LONG));
        }
        if (edit && input.version() == null) {
            problems.add(FieldViolation.of("version", FieldErrorCode.REQUIRED));
        }
        throwIfAny(problems);
    }

    /**
     * 학년도 이름 검사: YYYY-YYYY, 연속, 미래 아님.
     * A school year name: YYYY-(YYYY+1), starting no later than this calendar year.
     *
     * @param name  e.g. 2014-2015
     * @param today today in Cambodia
     * @return whether it is valid
     */
    // req: FR-STU-006, BR-008 (prior years typed by hand)
    public static boolean validYear(String name, LocalDate today) {
        Matcher m = YEAR.matcher(name);
        if (!m.matches()) {
            return false;
        }
        int start = Integer.parseInt(m.group(1));
        return Integer.parseInt(m.group(2)) == start + 1 && start >= 1979 && start <= today.getYear();
    }

    // ------------------------------------------------------------------------------------------------ certificates

    /**
     * 증명서 목록.
     * The student's certificates.
     *
     * @param studentId student
     * @return certificates
     */
    // req: API-TRF-05
    public List<Certificate> certificateList(long studentId) {
        userTx.executeWithoutResult(s -> guard.requireSchool(VIEW, currentSchool(studentId)));
        // the issuing school may be an earlier one: its name is read with system scope after the check
        return systemReads.read(() -> certificates(studentId));
    }

    /**
     * 증명서 추가.
     * Adds a certificate (STUDENT_EDIT for the current school).
     *
     * @param studentId student
     * @param input     certificate
     * @return the certificate
     */
    // req: API-TRF-05
    public Certificate addCertificate(long studentId, CertificateInput input) {
        Long id = userTx.execute(s -> {
            long school = currentSchool(studentId);
            guard.requireSchool(EDIT, school);
            checkCertificate(input, false);
            GeneratedKeyHolder keys = new GeneratedKeyHolder();
            jdbc.sql("""
                            insert into student_certificates (student_id, certificate_type, academic_year_id,
                                   academic_year_name, school_id, certificate_number, issued_on, note, entered_by)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                    .param(studentId).param(input.certificateType()).param(input.academicYearId())
                    .param(input.academicYearId() == null ? input.academicYear().strip() : null)
                    .param(input.schoolId()).param(blankToNull(input.certificateNumber())).param(input.issuedOn())
                    .param(blankToNull(input.note())).param(CurrentUsers.require().userId())
                    .update(keys, "id");
            long certificateId = keys.getKeyAs(Number.class).longValue();
            audit.record(new AuditEntry("INSERT", "student_certificates", certificateId, school, null,
                    certificateData(input), null));
            return certificateId;
        });
        return findCertificate(studentId, id);
    }

    /**
     * 증명서 수정 (버전 확인).
     * Edits a certificate (optimistic version).
     *
     * @param studentId     student
     * @param certificateId certificate
     * @param input         certificate with the version the client saw
     * @return the certificate
     */
    // req: API-TRF-05
    public Certificate updateCertificate(long studentId, long certificateId, CertificateInput input) {
        userTx.executeWithoutResult(s -> {
            long school = currentSchool(studentId);
            guard.requireSchool(EDIT, school);
            checkCertificate(input, true);
            int n = jdbc.sql("""
                            update student_certificates
                            set certificate_type = ?, academic_year_id = ?, academic_year_name = ?, school_id = ?,
                                certificate_number = ?, issued_on = ?, note = ?, updated_by = ?, updated_at = ?,
                                version = version + 1
                            where id = ? and student_id = ? and version = ?""")
                    .param(input.certificateType()).param(input.academicYearId())
                    .param(input.academicYearId() == null ? input.academicYear().strip() : null)
                    .param(input.schoolId()).param(blankToNull(input.certificateNumber())).param(input.issuedOn())
                    .param(blankToNull(input.note())).param(CurrentUsers.require().userId())
                    .param(Timestamp.from(clock.instant()))
                    .param(certificateId).param(studentId).param(input.version())
                    .update();
            if (n == 0) {
                throw notFoundOrConflict("student_certificates", certificateId, studentId);
            }
            audit.record(new AuditEntry("UPDATE", "student_certificates", certificateId, school, null,
                    certificateData(input), null));
        });
        return findCertificate(studentId, certificateId);
    }

    private Certificate findCertificate(long studentId, long id) {
        return certificateList(studentId).stream().filter(c -> c.certificateId().equals(String.valueOf(id)))
                .findFirst().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private void checkCertificate(CertificateInput input, boolean edit) {
        List<FieldViolation> problems = new ArrayList<>();
        if (input.certificateType() == null) {
            problems.add(FieldViolation.of("certificateType", FieldErrorCode.REQUIRED));
        } else if (!CERTIFICATE_TYPES.contains(input.certificateType())) {
            problems.add(FieldViolation.of("certificateType", FieldErrorCode.INVALID_VALUE));
        }
        if (input.academicYearId() != null) {
            int n = jdbc.sql("select count(*) from academic_years where id = ?").param(input.academicYearId())
                    .query(Integer.class).single();
            if (n == 0) {
                problems.add(FieldViolation.of("academicYearId", FieldErrorCode.INVALID_VALUE));
            }
        } else if (input.academicYear() == null || input.academicYear().isBlank()) {
            problems.add(FieldViolation.of("academicYear", FieldErrorCode.REQUIRED));
        } else if (!validYear(input.academicYear().strip(), SchoolTime.today(clock))) {
            problems.add(FieldViolation.of("academicYear", FieldErrorCode.INVALID_FORMAT));
        }
        if (input.schoolId() != null && !schoolExists(input.schoolId())) {
            problems.add(FieldViolation.of("schoolId", FieldErrorCode.INVALID_VALUE));
        }
        if (input.certificateNumber() != null && input.certificateNumber().length() > 50) {
            problems.add(FieldViolation.of("certificateNumber", FieldErrorCode.TOO_LONG));
        }
        if (input.issuedOn() != null && input.issuedOn().isAfter(SchoolTime.today(clock))) {
            problems.add(FieldViolation.of("issuedOn", FieldErrorCode.DATE_IN_FUTURE));
        }
        if (input.note() != null && input.note().length() > 300) {
            problems.add(FieldViolation.of("note", FieldErrorCode.TOO_LONG));
        }
        if (edit && input.version() == null) {
            problems.add(FieldViolation.of("version", FieldErrorCode.REQUIRED));
        }
        throwIfAny(problems);
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /** The student's current school, read under the caller's row-level scope (404 when not visible). */
    private long currentSchool(long studentId) {
        return jdbc.sql("select school_id from students where id = ?").param(studentId).query(Long.class)
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private boolean gradeExists(int gradeId) {
        return jdbc.sql("select count(*) from grades where id = ?").param(gradeId).query(Integer.class).single() > 0;
    }

    /** A school anywhere in the country (names are public; the earlier school is often outside the scope). */
    private boolean schoolExists(long schoolId) {
        return systemReads.read(() -> jdbc.sql("select count(*) from schools where id = ?").param(schoolId)
                .query(Integer.class).single() > 0);
    }

    private ApiException notFoundOrConflict(String table, long id, long studentId) {
        int exists = jdbc.sql("select count(*) from " + table + " where id = ? and student_id = ?").param(id)
                .param(studentId).query(Integer.class).single();
        return new ApiException(exists == 0 ? ErrorCode.NOT_FOUND : ErrorCode.VERSION_CONFLICT);
    }

    private static void throwIfAny(List<FieldViolation> problems) {
        if (!problems.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(), problems, Map.of());
        }
    }

    private static String schoolText(PriorYearInput input) {
        return input.schoolId() != null ? null : input.schoolName().strip();
    }

    private static Map<String, Object> priorData(PriorYearInput input) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("academicYear", input.academicYear());
        data.put("gradeId", input.gradeId());
        data.put("schoolId", input.schoolId());
        data.put("schoolName", input.schoolName());
        data.put("result", input.result());
        data.put("average", input.average());
        return data;
    }

    private static Map<String, Object> certificateData(CertificateInput input) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("certificateType", input.certificateType());
        data.put("academicYearId", input.academicYearId());
        data.put("academicYear", input.academicYear());
        data.put("schoolId", input.schoolId());
        data.put("certificateNumber", input.certificateNumber());
        data.put("issuedOn", input.issuedOn());
        return data;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String plain(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    private static Integer intOrNull(ResultSet rs, int column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static String idOrNull(ResultSet rs, int column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : String.valueOf(value);
    }

    private static String day(Timestamp at) {
        return at == null ? null : at.toInstant().atZone(SchoolTime.ZONE).toLocalDate().toString();
    }
}
