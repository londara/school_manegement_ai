package kh.sms.exam.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import kh.sms.jobs.ExcelSheets;
import kh.sms.jobs.ExcelSheets.Column;
import kh.sms.jobs.ExcelSheets.DataRow;
import kh.sms.jobs.FileService;
import kh.sms.jobs.ImportRows;
import kh.sms.jobs.JobContext;
import kh.sms.jobs.JobFailure;
import kh.sms.jobs.JobHandler;
import kh.sms.jobs.JobQueue;
import kh.sms.jobs.JobResult;
import kh.sms.people.application.StudentImportService;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.i18n.MessageResolver;
import kh.sms.shared.security.AccessGuard;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 국가시험 결과 엑셀 가져오기 (작업): 공식 발표 명단을 학교가 옮겨 넣는다.
 * Import of one year's Grade 9 or Grade 12 results for a school from Excel, as a background job: the student is
 * matched by student code at this school only, a code that does not match is reported (never guessed), nothing is
 * imported when any row has a problem, and a result already on record is replaced (a file can run twice).
 *
 * <p>The columns are provisional until the PM's sample of the official published lists arrives (S7 §4): code,
 * candidate number, overall grade, total, passed, Grade 12 track.
 */
// req: API-NEX-01, BR-041, FR-RES-006, FR-STU-003 (same import rules), S7-T06
@Service
public class NationalExamImportService implements JobHandler {

    static final String TYPE = "NATIONAL_EXAM_IMPORT";

    /** 양식 열. Template columns. */
    public static final List<Column> COLUMNS = List.of(
            new Column("studentCode", "អត្តលេខសិស្ស", "Student ID", true),
            new Column("candidateNumber", "លេខបេក្ខជន", "Candidate number", false),
            new Column("overallGrade", "និទ្ទេស", "Grade (A–F)", true),
            new Column("totalScore", "ពិន្ទុសរុប", "Total score", false),
            new Column("passed", "ជាប់ (បាទ/ទេ)", "Passed (Y/N)", false),
            new Column("track", "ផ្នែក (ថ្នាក់ទី១២)", "Track (Grade 12)", false));

    /**
     * 작업 입력.
     * Job input.
     *
     * @param fileId         uploaded file
     * @param academicYearId year of the exam
     * @param examType       GRADE_9 or GRADE_12
     */
    public record Payload(long fileId, long academicYearId, String examType) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final JobQueue jobs;
    private final FileService files;
    private final MessageResolver messages;
    private final NationalExamService exams;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readOnly;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc         JDBC client
     * @param guard        access guard
     * @param jobs         job queue
     * @param files        files
     * @param messages     messages
     * @param exams        exam results
     * @param transactions transaction manager
     */
    public NationalExamImportService(JdbcClient jdbc, AccessGuard guard, JobQueue jobs, FileService files,
            MessageResolver messages, NationalExamService exams, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.jobs = jobs;
        this.files = files;
        this.messages = messages;
        this.exams = exams;
        this.transaction = new TransactionTemplate(transactions);
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
    }

    @Override
    public String type() {
        return TYPE;
    }

    /**
     * 양식.
     * The template (needs STUDENT_EDIT).
     *
     * @return xlsx bytes
     */
    // req: API-NEX-01
    public byte[] template() {
        guard.require(NationalExamService.EDIT);
        return ExcelSheets.template("NationalExam", COLUMNS, List.of(
                "ជួរទី១ ជាចំណងជើង — កុំកែប្រែ។ សញ្ញា * = ត្រូវបំពេញ។ / Row 1 is the heading. * = required.",
                "ចម្លងពីបញ្ជីលទ្ធផលផ្លូវការ។ / Copy from the official published results.",
                "និទ្ទេស / Grade: A, B, C, D, E, F (F = ធ្លាក់ / failed)",
                "ជាប់ / Passed: បាទ/ទេ, Y/N — ទទេ = តាមនិទ្ទេស / empty = from the grade",
                "លទ្ធផលដែលមានរួច នឹងត្រូវជំនួស។ / A result already on record is replaced."));
    }

    /**
     * 가져오기 대기열 (학교의 STUDENT_EDIT, 본인 업로드).
     * Queues an import for one year and exam.
     *
     * @param schoolId       school the exam was sat from
     * @param fileId         uploaded file
     * @param academicYearId year
     * @param examType       GRADE_9 or GRADE_12
     * @return the job
     */
    // req: API-NEX-01
    @Transactional
    public StudentImportService.Queued start(long schoolId, long fileId, long academicYearId, String examType) {
        guard.requireSchool(NationalExamService.EDIT, schoolId);
        List<FieldViolation> problems = new ArrayList<>();
        if (!NationalExamService.TYPES.contains(examType)) {
            problems.add(FieldViolation.of("examType", FieldErrorCode.INVALID_VALUE));
        }
        if (jdbc.sql("select count(*) from academic_years where id = ?").param(academicYearId).query(Integer.class)
                .single() == 0) {
            problems.add(FieldViolation.of("academicYearId", FieldErrorCode.INVALID_VALUE));
        }
        if (!problems.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(), problems, Map.of());
        }
        ImportRows.requireOwnUpload(jdbc, fileId);
        return new StudentImportService.Queued(String.valueOf(jobs.enqueue(TYPE, schoolId,
                new Payload(fileId, academicYearId, examType))));
    }

    @Override
    public JobResult run(JobContext context) {
        Map<String, Object> done = context.recordedResult();
        if (done != null) {
            return JobResult.of(done);
        }
        long schoolId = context.schoolId();
        Payload payload = context.payload(Payload.class);
        byte[] content = files.readForJob(payload.fileId(), context.requestedBy());
        List<DataRow> rows = ExcelSheets.read(content, COLUMNS);
        if (rows.isEmpty()) {
            throw new JobFailure(ErrorCode.IMPORT_TEMPLATE_INVALID);
        }
        ImportRows check = new ImportRows(messages, readOnly.execute(
                status -> ImportRows.localeOf(jdbc, context.requestedBy())));
        List<NationalExamService.Checked> checked = readOnly.execute(status -> checkRows(rows, schoolId, payload,
                check));
        check.failIfAny(COLUMNS, rows, files, schoolId, context.requestedBy(),
                "national-exam-import-errors-" + context.id() + ".xlsx");
        int[] counts = transaction.execute(status -> {
            int added = 0;
            int replaced = 0;
            for (NationalExamService.Checked c : checked) {
                if (exams.replace(schoolId, c, context.requestedBy(), "IMPORT job " + context.id())) {
                    replaced++;
                } else {
                    added++;
                }
            }
            context.recordResult(Map.of("added", added, "replaced", replaced));
            return new int[] {added, replaced};
        });
        return JobResult.of(Map.of("added", counts[0], "replaced", counts[1]));
    }

    private List<NationalExamService.Checked> checkRows(List<DataRow> rows, long schoolId, Payload payload,
            ImportRows check) {
        Set<Long> seen = new HashSet<>();
        List<NationalExamService.Checked> checked = new ArrayList<>();
        for (DataRow row : rows) {
            Long studentId = null;
            String code = row.get("studentCode");
            if (code == null) {
                check.field(row, "studentCode", FieldErrorCode.REQUIRED);
            } else {
                studentId = exams.studentAt(schoolId, code);
                if (studentId == null) {
                    check.error(row, ErrorCode.STUDENT_CODE_NOT_FOUND, Map.of("value", code.strip()));
                } else if (!seen.add(studentId) || exams.recordedByAnotherSchool(studentId,
                        payload.academicYearId(), payload.examType(), schoolId)) {
                    // twice in the file, or recorded by another school (S7-SEC-02): that school corrects it
                    check.error(row, ErrorCode.NATIONAL_EXAM_EXISTS, Map.of());
                }
            }
            String grade = row.get("overallGrade") == null ? null : row.get("overallGrade").strip()
                    .toUpperCase(Locale.ROOT);
            if (grade == null) {
                check.field(row, "overallGrade", FieldErrorCode.REQUIRED);
            } else if (!NationalExamService.GRADES.contains(grade)) {
                check.field(row, "overallGrade", FieldErrorCode.INVALID_VALUE);
                grade = null;
            }
            BigDecimal total = total(row, check);
            Boolean passed = passed(row, check);
            Integer track = track(row, payload.examType(), check);
            String candidate = check.text(row, "candidateNumber", false, 30);
            if (studentId != null && grade != null) {
                checked.add(new NationalExamService.Checked(studentId, payload.academicYearId(), payload.examType(),
                        candidate == null ? null : KhmerDigits.toWestern(candidate).strip(), track, total, grade,
                        passed != null ? passed : !"F".equals(grade), null));
            }
        }
        return checked;
    }

    private static BigDecimal total(DataRow row, ImportRows check) {
        String value = row.get("totalScore");
        if (value == null) {
            return null;
        }
        try {
            BigDecimal total = new BigDecimal(KhmerDigits.toWestern(value).strip());
            if (total.signum() >= 0 && total.scale() <= 2 && total.compareTo(BigDecimal.valueOf(1000)) <= 0) {
                return total;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        check.field(row, "totalScore", FieldErrorCode.INVALID_VALUE);
        return null;
    }

    private static Boolean passed(DataRow row, ImportRows check) {
        String value = row.get("passed");
        if (value == null) {
            return null;
        }
        return switch (value.strip().toUpperCase(Locale.ROOT)) {
            case "Y", "YES", "TRUE", "បាទ", "ជាប់" -> true;
            case "N", "NO", "FALSE", "ទេ", "ធ្លាក់" -> false;
            default -> {
                check.field(row, "passed", FieldErrorCode.INVALID_VALUE);
                yield null;
            }
        };
    }

    private Integer track(DataRow row, String examType, ImportRows check) {
        String value = row.get("track");
        if (value == null) {
            return null;
        }
        Integer id = "GRADE_12".equals(examType) ? jdbc.sql(
                        "select id from tracks where upper(code) = upper(?) or name_kh = ? or upper(name_en) = upper(?)")
                .param(value.strip()).param(value.strip()).param(value.strip()).query(Integer.class).optional()
                .orElse(null) : null;
        if (id == null) {
            check.field(row, "track", FieldErrorCode.INVALID_VALUE);
        }
        return id;
    }
}
