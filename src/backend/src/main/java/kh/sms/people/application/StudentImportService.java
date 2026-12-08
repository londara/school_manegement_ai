package kh.sms.people.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.classes.application.ClassService;
import kh.sms.jobs.ExcelSheets.Column;
import kh.sms.jobs.ExcelSheets.DataRow;
import kh.sms.jobs.ExcelSheets;
import kh.sms.jobs.FileService;
import kh.sms.jobs.JobContext;
import kh.sms.jobs.JobFailure;
import kh.sms.jobs.JobHandler;
import kh.sms.jobs.JobQueue;
import kh.sms.jobs.JobResult;
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.i18n.MessageResolver;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 학생 엑셀 가져오기 (작업): 학생 + 보호자 + 등록, 전부 또는 전무, 행별 오류 보고서.
 * Student import from Excel as a background job: students, their main guardian and (optionally) their class in
 * the current year. Every row is checked first; if any row has an error, nothing is imported and the user gets
 * a report file with the errors next to their rows. Otherwise all rows are written in one transaction.
 *
 * <p>The request that queues the job checks STUDENT_EDIT for the school; the job then works only inside
 * {@code job.school_id}. Class S fields are not imported (they need their own permission and are entered on the
 * student form).
 */
// req: FR-STU-003, API-STU-12, API-STU-13, BR-001/003/005/009, BR-002, ADR-007
@Service
public class StudentImportService implements JobHandler {

    static final String TYPE = "STUDENT_IMPORT";

    /** 양식 열. Template columns (order matters). */
    public static final List<Column> COLUMNS = List.of(
            new Column("studentCode", "អត្តលេខសិស្ស", "Student ID", false),
            new Column("nameKh", "ឈ្មោះ (ខ្មែរ)", "Name (Khmer)", true),
            new Column("nameLatin", "ឈ្មោះ (ឡាតាំង)", "Name (Latin)", false),
            new Column("gender", "ភេទ (ប្រុស/ស្រី)", "Sex (M/F)", true),
            new Column("dateOfBirth", "ថ្ងៃខែឆ្នាំកំណើត", "Date of birth", true),
            new Column("placeOfBirth", "ទីកន្លែងកំណើត", "Place of birth", false),
            new Column("village", "ភូមិ", "Village", false),
            new Column("addressDetail", "អាសយដ្ឋាន", "Address", false),
            new Column("className", "ថ្នាក់", "Class", false),
            new Column("guardianNameKh", "ឈ្មោះអាណាព្យាបាល", "Guardian name", false),
            new Column("guardianRelationship", "ត្រូវជា", "Relationship", false),
            new Column("guardianPhone", "លេខទូរស័ព្ទអាណាព្យាបាល", "Guardian phone", false));

    private static final Map<String, String> RELATIONSHIPS = Map.ofEntries(
            Map.entry("FATHER", "FATHER"), Map.entry("ឪពុក", "FATHER"),
            Map.entry("MOTHER", "MOTHER"), Map.entry("ម្តាយ", "MOTHER"), Map.entry("ម្ដាយ", "MOTHER"),
            Map.entry("GRANDPARENT", "GRANDPARENT"), Map.entry("ជីដូនជីតា", "GRANDPARENT"),
            Map.entry("SIBLING", "SIBLING"), Map.entry("បងប្អូន", "SIBLING"),
            Map.entry("GUARDIAN", "GUARDIAN"), Map.entry("អាណាព្យាបាល", "GUARDIAN"),
            Map.entry("OTHER", "OTHER"), Map.entry("ផ្សេងៗ", "OTHER"));

    /**
     * 작업 입력.
     * Job input.
     *
     * @param fileId           uploaded file
     * @param confirmDuplicates import rows even when a student with the same name and date of birth exists
     */
    public record Payload(long fileId, boolean confirmDuplicates) {
    }

    /**
     * 대기열 결과.
     * The queued job.
     *
     * @param jobId job ID (poll {@code GET /api/v1/jobs/{jobId}})
     */
    public record Queued(String jobId) {
    }

    private record Checked(DataRow row, String code, String nameKh, String nameLatin, String gender, LocalDate dob,
            String placeOfBirth, String village, String address, Long classId, String guardianName,
            String relationship, String guardianPhone) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final JobQueue jobs;
    private final FileService files;
    private final MessageResolver messages;
    private final StudentService students;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readOnly;
    private final Clock clock;
    private final ClassService classes;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc         JDBC client
     * @param guard        access guard
     * @param audit        audit log
     * @param jobs         job queue
     * @param files        files
     * @param messages     messages (report language)
     * @param students     students (temporary codes)
     * @param transactions transaction manager
     * @param clock        clock
     * @param classes      classes (clears the class-list cache after enrolling)
     */
    public StudentImportService(JdbcClient jdbc, AccessGuard guard, AuditService audit, JobQueue jobs,
            FileService files, MessageResolver messages, StudentService students,
            PlatformTransactionManager transactions, Clock clock, ClassService classes) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.jobs = jobs;
        this.files = files;
        this.messages = messages;
        this.students = students;
        this.transaction = new TransactionTemplate(transactions);
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
        this.clock = clock;
        this.classes = classes;
    }

    @Override
    public String type() {
        return TYPE;
    }

    /**
     * 양식 다운로드 (STUDENT_EDIT).
     * The import template (needs STUDENT_EDIT).
     *
     * @return xlsx bytes
     */
    // req: API-STU-13
    public byte[] template() {
        guard.require(StudentService.STUDENT_EDIT);
        return ExcelSheets.template("Students", COLUMNS, List.of(
                "ជួរទី១ ជាចំណងជើង — កុំកែប្រែ។ សញ្ញា * = ត្រូវបំពេញ។",
                "Row 1 is the heading — do not change it. * = required.",
                "អត្តលេខសិស្ស: ទុកទំនេរ បើមិនទាន់មាន — ប្រព័ន្ធនឹងផ្តល់លេខបណ្តោះអាសន្ន TMP-។",
                "Student ID: leave empty if the official ID is not known yet; a temporary TMP- ID is given.",
                "ភេទ: ប្រុស / ស្រី (ឬ M / F)។ ថ្ងៃខែឆ្នាំកំណើត: 2014-03-25 ឬ 25/3/2014។",
                "Sex: M / F (or ប្រុស / ស្រី). Date of birth: 2014-03-25 or 25/3/2014.",
                "ថ្នាក់: ឈ្មោះថ្នាក់ក្នុងឆ្នាំសិក្សាបច្ចុប្បន្ន (ឧ. 7A) — ថ្នាក់ត្រូវតែមានរួច។",
                "Class: name of a class of the current year (e.g. 7A); the class must already exist.",
                "ត្រូវជា: ឪពុក, ម្តាយ, ជីដូនជីតា, បងប្អូន, អាណាព្យាបាល, ផ្សេងៗ (ឬ FATHER, MOTHER, ...)។",
                "Relationship: FATHER, MOTHER, GRANDPARENT, SIBLING, GUARDIAN, OTHER.",
                "ប្រសិនបើមានជួរណាមួយខុស គ្មានទិន្នន័យណាមួយត្រូវបាននាំចូលទេ ហើយអ្នកនឹងទទួលបានរបាយការណ៍កំហុស។",
                "If any row has an error nothing is imported and you get an error report.",
                "អតិបរមា ២០០០ ជួរ។ / At most 2000 rows."));
    }

    /**
     * 가져오기 작업 대기열에 넣기 (202).
     * Queues an import of an uploaded file for the school (STUDENT_EDIT in scope; the file must be the caller's
     * own upload).
     *
     * @param schoolId          school
     * @param fileId            uploaded file
     * @param confirmDuplicates import possible duplicates too
     * @return the job
     */
    // req: API-STU-12
    @Transactional
    public Queued start(long schoolId, long fileId, boolean confirmDuplicates) {
        guard.requireSchool(StudentService.STUDENT_EDIT, schoolId);
        requireOwnUpload(jdbc, fileId);
        return new Queued(String.valueOf(jobs.enqueue(TYPE, schoolId, new Payload(fileId, confirmDuplicates))));
    }

    static void requireOwnUpload(JdbcClient jdbc, long fileId) {
        int n = jdbc.sql("select count(*) from files where id = ? and owner_user_id = ? and purpose = 'IMPORT_UPLOAD'")
                .param(fileId).param(CurrentUsers.require().userId()).query(Integer.class).single();
        if (n == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                    List.of(kh.sms.shared.error.FieldViolation.of("fileId", FieldErrorCode.INVALID_VALUE)), Map.of());
        }
    }

    /**
     * 작업 실행: 검사 → (오류 시 보고서) → 한 트랜잭션으로 저장.
     * Runs the import: check all rows, report errors, or write everything in one transaction.
     *
     * @param context job context
     * @return counts
     */
    // req: FR-STU-003
    @Override
    public JobResult run(JobContext context) {
        // A retry after the write committed (e.g. marking the job done failed) must not import twice.
        Map<String, Object> done = context.recordedResult();
        if (done != null) {
            return JobResult.of(done);
        }
        Payload payload = context.payload(Payload.class);
        long schoolId = context.schoolId();
        byte[] content = files.readForJob(payload.fileId(), context.requestedBy());
        context.progress(5, "READ");
        List<DataRow> rows = ExcelSheets.read(content, COLUMNS);
        if (rows.isEmpty()) {
            throw new JobFailure(ErrorCode.IMPORT_TEMPLATE_INVALID);
        }
        // The checks read in a transaction: row-level security gets the worker's system scope only at
        // transaction start (outside one, PostgreSQL would hide every class and existing code).
        record CheckRun(ImportRows rows, List<Checked> checked) {
        }
        CheckRun run = readOnly.execute(status -> {
            ImportRows check = new ImportRows(messages, ImportRows.localeOf(jdbc, context.requestedBy()));
            return new CheckRun(check, check(rows, schoolId, payload.confirmDuplicates(), check));
        });
        context.progress(40, "CHECKED");
        run.rows().failIfAny(COLUMNS, rows, files, schoolId, context.requestedBy(),
                "import-errors-" + context.id() + ".xlsx");
        Map<String, Integer> counts = transaction.execute(status -> {
            Map<String, Integer> written = write(run.checked(), schoolId, context);
            context.recordResult(written);
            return written;
        });
        return JobResult.of(counts);
    }

    private List<Checked> check(List<DataRow> rows, long schoolId, boolean confirmDuplicates, ImportRows check) {
        LocalDate today = SchoolTime.today(clock); // Cambodia date, not the UTC server date
        String pattern = jdbc.sql("select setting_value from system_settings where setting_key = 'student_code_pattern'")
                .query(String.class).optional().orElse("^[0-9A-Za-z-]{4,30}$");
        Map<String, Long> classIds = new HashMap<>();
        jdbc.sql("""
                        select c.name, c.id from classes c join academic_years y on y.id = c.academic_year_id
                        where c.school_id = ? and y.is_current""")
                .param(schoolId)
                .query((rs, n) -> classIds.put(rs.getString(1).trim().toUpperCase(Locale.ROOT), rs.getLong(2)))
                .list();
        Set<String> codesInFile = new HashSet<>();
        Set<String> peopleInFile = new HashSet<>();
        List<Checked> result = new ArrayList<>();
        for (DataRow row : rows) {
            String code = null;
            if (row.get("studentCode") != null) {
                code = KhmerDigits.toWestern(row.get("studentCode")).trim().toUpperCase(Locale.ROOT);
                if (code.startsWith(StudentService.TEMP_PREFIX) || !Pattern.matches(pattern, code)) {
                    check.field(row, "studentCode", FieldErrorCode.INVALID_FORMAT);
                    code = null;
                } else if (!codesInFile.add(code) || jdbc.sql("select count(*) from students where student_code = ?")
                        .param(code).query(Integer.class).single() > 0) {
                    check.error(row, ErrorCode.DUPLICATE_CODE, Map.of("field", "ID", "value", code));
                    code = null;
                }
            }
            String nameKh = check.text(row, "nameKh", true, 200);
            String nameLatin = check.text(row, "nameLatin", false, 200);
            String gender = check.gender(row, "gender", true);
            LocalDate dob = check.pastDate(row, "dateOfBirth", true, today);
            String place = check.text(row, "placeOfBirth", false, 200);
            String village = check.text(row, "village", false, 100);
            String address = check.text(row, "addressDetail", false, 300);
            Long classId = null;
            if (row.get("className") != null) {
                classId = classIds.get(row.get("className").trim().toUpperCase(Locale.ROOT));
                if (classId == null) {
                    check.field(row, "className", FieldErrorCode.INVALID_VALUE);
                }
            }
            String guardian = check.text(row, "guardianNameKh", false, 200);
            String relationship = null;
            String phone = check.phone(row, "guardianPhone");
            boolean anyGuardian = row.get("guardianNameKh") != null || row.get("guardianRelationship") != null
                    || row.get("guardianPhone") != null;
            if (anyGuardian) {
                if (row.get("guardianNameKh") == null) {
                    check.field(row, "guardianNameKh", FieldErrorCode.REQUIRED);
                }
                String rel = row.get("guardianRelationship");
                relationship = rel == null ? "GUARDIAN" : RELATIONSHIPS.get(rel.trim().toUpperCase(Locale.ROOT));
                if (relationship == null) {
                    check.field(row, "guardianRelationship", FieldErrorCode.INVALID_VALUE);
                }
            }
            if (nameKh != null && dob != null && !confirmDuplicates) {
                String person = nameKh + "|" + dob;
                String existing = jdbc.sql("select student_code from students where school_id = ? and name_kh = ?"
                        + " and date_of_birth = ? order by id").param(schoolId).param(nameKh).param(dob)
                        .query(String.class).list().stream().findFirst().orElse(null);
                if (existing != null) {
                    check.error(row, ErrorCode.POSSIBLE_DUPLICATE_STUDENT, Map.of("studentCode", existing));
                } else if (!peopleInFile.add(person)) {
                    check.error(row, ErrorCode.POSSIBLE_DUPLICATE_STUDENT, Map.of("studentCode", "-"));
                }
            }
            result.add(new Checked(row, code, nameKh, nameLatin, gender, dob, place, village, address, classId,
                    guardian, relationship, phone));
        }
        return result;
    }

    private Map<String, Integer> write(List<Checked> rows, long schoolId, JobContext context) {
        LocalDate today = SchoolTime.today(clock); // Cambodia date, not the UTC server date
        String reason = "IMPORT job " + context.id();
        Map<String, Long> guardians = new HashMap<>();
        int studentsAdded = 0;
        int guardiansAdded = 0;
        int enrollments = 0;
        for (Checked c : rows) {
            String code = c.code() != null ? c.code() : students.newTemporaryCode();
            GeneratedKeyHolder keys = new GeneratedKeyHolder();
            jdbc.sql("""
                            insert into students (student_code, school_id, name_kh, name_latin, gender, date_of_birth,
                                                  place_of_birth, village, address_detail)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                    .param(code).param(schoolId).param(c.nameKh()).param(c.nameLatin()).param(c.gender())
                    .param(c.dob()).param(c.placeOfBirth()).param(c.village()).param(c.address())
                    .update(keys, "id");
            long studentId = keys.getKeyAs(Number.class).longValue();
            studentsAdded++;
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("studentCode", code);
            data.put("nameKh", c.nameKh());
            data.put("row", c.row().number());
            audit.record(new AuditEntry("INSERT", "students", studentId, schoolId, null, data, reason));
            if (c.guardianName() != null) {
                // siblings in the same file share one guardian (same name and phone)
                String guardianKey = c.guardianName() + "|" + (c.guardianPhone() == null ? "" : c.guardianPhone());
                Long guardianId = guardians.get(guardianKey);
                if (guardianId == null) {
                    GeneratedKeyHolder gk = new GeneratedKeyHolder();
                    jdbc.sql("insert into guardians (name_kh, phone, registered_school_id) values (?, ?, ?)")
                            .param(c.guardianName()).param(c.guardianPhone()).param(schoolId).update(gk, "id");
                    guardianId = gk.getKeyAs(Number.class).longValue();
                    guardians.put(guardianKey, guardianId);
                    guardiansAdded++;
                }
                jdbc.sql("""
                                insert into student_guardians (student_id, guardian_id, relationship, is_primary)
                                values (?, ?, ?, true)""")
                        .param(studentId).param(guardianId).param(c.relationship()).update();
            }
            if (c.classId() != null) {
                jdbc.sql("""
                                insert into enrollments (student_id, class_id, school_id, enrolled_on)
                                values (?, ?, ?, ?)""")
                        .param(studentId).param(c.classId()).param(schoolId).param(today).update();
                enrollments++;
            }
            if (studentsAdded % 50 == 0) {
                context.progress(40 + (int) (60.0 * studentsAdded / rows.size()), "WRITING");
            }
        }
        if (enrollments > 0) {
            jdbc.sql("select id from academic_years where is_current").query(Long.class).optional()
                    .ifPresent(year -> classes.evictAfterCommit(schoolId, year));
        }
        return Map.of("students", studentsAdded, "guardians", guardiansAdded, "enrollments", enrollments);
    }
}
