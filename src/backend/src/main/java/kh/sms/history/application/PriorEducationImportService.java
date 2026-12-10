package kh.sms.history.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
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
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.i18n.MessageResolver;
import kh.sms.shared.security.AccessGuard;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 이전 학년 엑셀 가져오기 (작업): 행별 오류 보고, 전부 또는 전무, 두 번 실행해도 안전.
 * Import of years before the system from Excel as a background job, with the same row-by-row error report as the
 * student import: all rows or none. The student is matched by student code <em>at this school only</em>; a row for
 * a year and grade already on record replaces it, so the same file can be imported twice.
 */
// req: API-TRF-08, FR-STU-007, FR-STU-003 (same import rules), S7-T05
@Service
public class PriorEducationImportService implements JobHandler {

    static final String TYPE = "PRIOR_EDUCATION_IMPORT";

    /** 양식 열. Template columns. */
    public static final List<Column> COLUMNS = List.of(
            new Column("studentCode", "អត្តលេខសិស្ស", "Student ID", true),
            new Column("academicYear", "ឆ្នាំសិក្សា", "School year", true),
            new Column("gradeId", "ថ្នាក់ទី", "Grade", true),
            new Column("schoolName", "សាលា", "School", true),
            new Column("result", "លទ្ធផល", "Result", false),
            new Column("average", "មធ្យមភាគ", "Average", false),
            new Column("note", "កំណត់សម្គាល់", "Note", false));

    private static final Map<String, String> RESULT_WORDS = Map.ofEntries(
            Map.entry("ឡើងថ្នាក់", "PROMOTED"), Map.entry("ត្រួតថ្នាក់", "REPEAT"),
            Map.entry("បញ្ចប់ការសិក្សា", "GRADUATED"), Map.entry("បោះបង់ការសិក្សា", "DROPPED_OUT"));

    /**
     * 작업 입력.
     * Job input.
     *
     * @param fileId uploaded file
     */
    public record Payload(long fileId) {
    }

    private record Checked(DataRow row, Long studentId, String year, Integer gradeId, Long schoolId,
            String schoolText, String result, BigDecimal average, String note) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final JobQueue jobs;
    private final FileService files;
    private final MessageResolver messages;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readOnly;
    private final Clock clock;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc         JDBC client
     * @param guard        access guard
     * @param audit        audit log
     * @param jobs         job queue
     * @param files        files
     * @param messages     messages
     * @param transactions transaction manager
     * @param clock        clock
     */
    public PriorEducationImportService(JdbcClient jdbc, AccessGuard guard, AuditService audit, JobQueue jobs,
            FileService files, MessageResolver messages, PlatformTransactionManager transactions, Clock clock) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.jobs = jobs;
        this.files = files;
        this.messages = messages;
        this.transaction = new TransactionTemplate(transactions);
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
        this.clock = clock;
    }

    @Override
    public String type() {
        return TYPE;
    }

    /**
     * 양식 (STUDENT_EDIT).
     * The template (needs STUDENT_EDIT).
     *
     * @return xlsx bytes
     */
    // req: API-TRF-08
    public byte[] template() {
        guard.require(HistoryService.EDIT);
        return ExcelSheets.template("PriorYears", COLUMNS, List.of(
                "ជួរទី១ ជាចំណងជើង — កុំកែប្រែ។ សញ្ញា * = ត្រូវបំពេញ។ / Row 1 is the heading. * = required.",
                "ឆ្នាំសិក្សា / School year: 2014-2015",
                "ថ្នាក់ទី / Grade: 1–12",
                "សាលា: លេខកូដ EMIS ឬឈ្មោះសាលា / School: EMIS code or the school's name",
                "លទ្ធផល: ឡើងថ្នាក់, ត្រួតថ្នាក់, បញ្ចប់ការសិក្សា, បោះបង់ការសិក្សា",
                "Result: PROMOTED, REPEAT, GRADUATED, DROPPED_OUT",
                "មធ្យមភាគ / Average: 0–100",
                "ឆ្នាំ និងថ្នាក់ដែលមានរួច នឹងត្រូវជំនួស។ / A year and grade already on record is replaced."));
    }

    /**
     * 가져오기 대기열 (학교의 STUDENT_EDIT, 본인 업로드).
     * Queues an import (STUDENT_EDIT for the school; the caller's own upload).
     *
     * @param schoolId school
     * @param fileId   uploaded file
     * @return the job
     */
    // req: API-TRF-08
    @Transactional
    public StudentImportService.Queued start(long schoolId, long fileId) {
        guard.requireSchool(HistoryService.EDIT, schoolId);
        ImportRows.requireOwnUpload(jdbc, fileId);
        return new StudentImportService.Queued(String.valueOf(jobs.enqueue(TYPE, schoolId, new Payload(fileId))));
    }

    @Override
    public JobResult run(JobContext context) {
        // A retry after the write committed must not import twice (ADR-007 #3).
        Map<String, Object> done = context.recordedResult();
        if (done != null) {
            return JobResult.of(done);
        }
        long schoolId = context.schoolId();
        byte[] content = files.readForJob(context.payload(Payload.class).fileId(), context.requestedBy());
        List<DataRow> rows = ExcelSheets.read(content, COLUMNS);
        if (rows.isEmpty()) {
            throw new JobFailure(ErrorCode.IMPORT_TEMPLATE_INVALID);
        }
        ImportRows check = new ImportRows(messages, readOnly.execute(
                status -> ImportRows.localeOf(jdbc, context.requestedBy())));
        List<Checked> checked = readOnly.execute(status -> checkRows(rows, schoolId, check));
        check.failIfAny(COLUMNS, rows, files, schoolId, context.requestedBy(),
                "prior-years-import-errors-" + context.id() + ".xlsx");
        int[] counts = transaction.execute(status -> {
            int[] written = write(checked, schoolId, context);
            context.recordResult(Map.of("added", written[0], "replaced", written[1]));
            return written;
        });
        return JobResult.of(Map.of("added", counts[0], "replaced", counts[1]));
    }

    private List<Checked> checkRows(List<DataRow> rows, long schoolId, ImportRows check) {
        LocalDate today = SchoolTime.today(clock);
        Set<String> seen = new HashSet<>();
        List<Checked> checked = new ArrayList<>();
        for (DataRow row : rows) {
            Long studentId = null;
            String code = row.get("studentCode") == null ? null : KhmerDigits.toWestern(row.get("studentCode")).strip();
            if (code == null) {
                check.field(row, "studentCode", FieldErrorCode.REQUIRED);
            } else {
                // only this school's students: another school's student is reached through a transfer
                studentId = jdbc.sql("select id from students where student_code = ? and school_id = ?")
                        .param(code).param(schoolId).query(Long.class).optional().orElse(null);
                if (studentId == null) {
                    check.error(row, ErrorCode.STUDENT_CODE_NOT_FOUND, Map.of("value", code));
                }
            }
            String year = row.get("academicYear") == null ? null
                    : KhmerDigits.toWestern(row.get("academicYear")).strip();
            if (year == null) {
                check.field(row, "academicYear", FieldErrorCode.REQUIRED);
            } else if (!HistoryService.validYear(year, today)) {
                check.field(row, "academicYear", FieldErrorCode.INVALID_FORMAT);
                year = null;
            }
            Integer grade = grade(row, check);
            if (studentId != null && year != null && grade != null && !seen.add(studentId + "/" + year + "/" + grade)) {
                check.error(row, ErrorCode.PRIOR_YEAR_EXISTS, Map.of());
            }
            Long school = null;
            String schoolText = check.text(row, "schoolName", true, 200);
            if (schoolText != null) {
                school = jdbc.sql("select id from schools where emis_code = ?")
                        .param(KhmerDigits.toWestern(schoolText).strip()).query(Long.class).optional().orElse(null);
            }
            checked.add(new Checked(row, studentId, year, grade, school, school == null ? schoolText : null,
                    result(row, check), average(row, check), check.text(row, "note", false, 300)));
        }
        return checked;
    }

    private Integer grade(DataRow row, ImportRows check) {
        String value = row.get("gradeId");
        if (value == null) {
            check.field(row, "gradeId", FieldErrorCode.REQUIRED);
            return null;
        }
        try {
            int grade = Integer.parseInt(KhmerDigits.toWestern(value).strip());
            if (jdbc.sql("select count(*) from grades where id = ?").param(grade).query(Integer.class).single() > 0) {
                return grade;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        check.field(row, "gradeId", FieldErrorCode.INVALID_VALUE);
        return null;
    }

    private static String result(DataRow row, ImportRows check) {
        String value = row.get("result");
        if (value == null) {
            return null;
        }
        String v = value.strip();
        String upper = v.toUpperCase(Locale.ROOT);
        if (HistoryService.RESULTS.contains(upper)) {
            return upper;
        }
        String word = RESULT_WORDS.get(v);
        if (word == null) {
            check.field(row, "result", FieldErrorCode.INVALID_VALUE);
        }
        return word;
    }

    private static BigDecimal average(DataRow row, ImportRows check) {
        String value = row.get("average");
        if (value == null) {
            return null;
        }
        try {
            BigDecimal average = new BigDecimal(KhmerDigits.toWestern(value).strip());
            if (average.signum() >= 0 && average.compareTo(HistoryService.MAX_AVERAGE) <= 0 && average.scale() <= 2) {
                return average;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        check.field(row, "average", FieldErrorCode.INVALID_VALUE);
        return null;
    }

    /** @return {added, replaced} */
    private int[] write(List<Checked> checked, long schoolId, JobContext context) {
        int added = 0;
        int replaced = 0;
        for (Checked c : checked) {
            Long existing = jdbc.sql("""
                            select id from prior_education_records
                            where student_id = ? and academic_year_name = ? and grade_id = ?""")
                    .param(c.studentId()).param(c.year()).param(c.gradeId()).query(Long.class).optional()
                    .orElse(null);
            long recordId;
            if (existing == null) {
                GeneratedKeyHolder keys = new GeneratedKeyHolder();
                jdbc.sql("""
                                insert into prior_education_records (student_id, academic_year_name, grade_id, school_id,
                                       school_name_text, result, average, note, entered_by)
                                values (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                        .param(c.studentId()).param(c.year()).param(c.gradeId()).param(c.schoolId())
                        .param(c.schoolText()).param(c.result()).param(c.average()).param(c.note())
                        .param(context.requestedBy())
                        .update(keys, "id");
                recordId = keys.getKeyAs(Number.class).longValue();
                added++;
            } else {
                jdbc.sql("""
                                update prior_education_records
                                set school_id = ?, school_name_text = ?, result = ?, average = ?, note = ?, updated_by = ?,
                                    updated_at = ?, version = version + 1
                                where id = ?""")
                        .param(c.schoolId()).param(c.schoolText()).param(c.result()).param(c.average())
                        .param(c.note()).param(context.requestedBy())
                        .param(java.sql.Timestamp.from(clock.instant())).param(existing)
                        .update();
                recordId = existing;
                replaced++;
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("studentId", c.studentId());
            data.put("academicYear", c.year());
            data.put("gradeId", c.gradeId());
            data.put("result", c.result());
            audit.record(new AuditEntry(existing == null ? "INSERT" : "UPDATE", "prior_education_records", recordId,
                    schoolId, null, data, "IMPORT job " + context.id()));
        }
        return new int[] {added, replaced};
    }
}
