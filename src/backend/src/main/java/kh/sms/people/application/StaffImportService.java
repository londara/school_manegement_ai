package kh.sms.people.application;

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
import kh.sms.jobs.ExcelSheets.Column;
import kh.sms.jobs.ExcelSheets.DataRow;
import kh.sms.jobs.ExcelSheets;
import kh.sms.jobs.FileService;
import kh.sms.jobs.ImportRows;
import kh.sms.jobs.JobContext;
import kh.sms.jobs.JobFailure;
import kh.sms.jobs.JobHandler;
import kh.sms.jobs.JobQueue;
import kh.sms.jobs.JobResult;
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
 * 교직원 엑셀 가져오기 (작업): 기록 + 이 학교 배치, 전부 또는 전무.
 * Staff import from Excel as a background job: staff records with their assignment to the school, all or
 * nothing, with the same row-by-row error report as the student import. A staff code that already exists is an
 * error (a person moving from another school is assigned with API-STF-05, keeping one record).
 */
// req: FR-ADM-004, API-STF-07, FR-STU-003 (same import rules)
@Service
public class StaffImportService implements JobHandler {

    static final String TYPE = "STAFF_IMPORT";

    /** 양식 열. Template columns. */
    public static final List<Column> COLUMNS = List.of(
            new Column("staffCode", "អត្តលេខមន្ត្រី", "Staff ID", false),
            new Column("nameKh", "ឈ្មោះ (ខ្មែរ)", "Name (Khmer)", true),
            new Column("nameLatin", "ឈ្មោះ (ឡាតាំង)", "Name (Latin)", false),
            new Column("gender", "ភេទ (ប្រុស/ស្រី)", "Sex (M/F)", false),
            new Column("dateOfBirth", "ថ្ងៃខែឆ្នាំកំណើត", "Date of birth", false),
            new Column("phone", "លេខទូរស័ព្ទ", "Phone", false),
            new Column("position", "មុខតំណែង", "Position", true),
            new Column("startDate", "ថ្ងៃចាប់ផ្តើម", "Start date", true));

    private static final Map<String, String> POSITIONS = Map.ofEntries(
            Map.entry("នាយក", "DIRECTOR"), Map.entry("នាយករង", "DEPUTY_DIRECTOR"), Map.entry("គ្រូ", "TEACHER"),
            Map.entry("គ្រូបង្រៀន", "TEACHER"), Map.entry("រដ្ឋបាល", "ADMIN_STAFF"), Map.entry("បណ្ណារក្ស", "LIBRARIAN"),
            Map.entry("ផ្សេងៗ", "OTHER"));

    /**
     * 작업 입력.
     * Job input.
     *
     * @param fileId uploaded file
     */
    public record Payload(long fileId) {
    }

    private record Checked(DataRow row, String code, String nameKh, String nameLatin, String gender, LocalDate dob,
            String phone, String position, LocalDate startDate) {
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
    public StaffImportService(JdbcClient jdbc, AccessGuard guard, AuditService audit, JobQueue jobs,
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
     * 양식 (STAFF_MANAGE).
     * The staff template (needs STAFF_MANAGE).
     *
     * @return xlsx bytes
     */
    // req: API-STF-07
    public byte[] template() {
        guard.require(StaffService.STAFF_MANAGE);
        return ExcelSheets.template("Staff", COLUMNS, List.of(
                "ជួរទី១ ជាចំណងជើង — កុំកែប្រែ។ សញ្ញា * = ត្រូវបំពេញ។ / Row 1 is the heading. * = required.",
                "មុខតំណែង: នាយក, នាយករង, គ្រូ, រដ្ឋបាល, បណ្ណារក្ស, ផ្សេងៗ",
                "Position: DIRECTOR, DEPUTY_DIRECTOR, TEACHER, ADMIN_STAFF, LIBRARIAN, OTHER",
                "កាលបរិច្ឆេទ / Dates: 2025-11-01 or 1/11/2025",
                "បុគ្គលិកដែលផ្ទេរមកពីសាលាផ្សេង: ប្រើ «ចាត់តាំង» មិនមែននាំចូលទេ។",
                "Staff moving from another school: use Assign, not import (one record per person)."));
    }

    /**
     * 가져오기 대기열 (STAFF_MANAGE, 본인 업로드).
     * Queues a staff import (STAFF_MANAGE for the school; the caller's own upload).
     *
     * @param schoolId school
     * @param fileId   uploaded file
     * @return the job
     */
    // req: API-STF-07
    @Transactional
    public StudentImportService.Queued start(long schoolId, long fileId) {
        guard.requireSchool(StaffService.STAFF_MANAGE, schoolId);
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
        // Checks read in a transaction so row-level security sees the worker's system scope.
        List<Checked> checked = readOnly.execute(status -> checkRows(rows, check));
        check.failIfAny(COLUMNS, rows, files, schoolId, context.requestedBy(),
                "staff-import-errors-" + context.id() + ".xlsx");
        int added = transaction.execute(status -> {
            int count = write(checked, schoolId, context);
            context.recordResult(Map.of("staff", count));
            return count;
        });
        return JobResult.of(Map.of("staff", added));
    }

    private List<Checked> checkRows(List<DataRow> rows, ImportRows check) {
        LocalDate today = SchoolTime.today(clock); // Cambodia date, not the UTC server date
        Set<String> codes = new HashSet<>();
        List<Checked> checked = new ArrayList<>();
        for (DataRow row : rows) {
            String code = row.get("staffCode") == null ? null
                    : KhmerDigits.toWestern(row.get("staffCode")).trim();
            if (code != null && (code.length() > 30 || !codes.add(code)
                    || jdbc.sql("select count(*) from staff where staff_code = ?").param(code).query(Integer.class)
                            .single() > 0)) {
                check.error(row, ErrorCode.DUPLICATE_CODE, Map.of("field", "ID", "value", code));
            }
            String position = row.get("position") == null ? null : position(row.get("position"));
            if (row.get("position") == null) {
                check.field(row, "position", FieldErrorCode.REQUIRED);
            } else if (position == null) {
                check.field(row, "position", FieldErrorCode.INVALID_VALUE);
            }
            LocalDate start = null;
            if (row.get("startDate") == null) {
                check.field(row, "startDate", FieldErrorCode.REQUIRED);
            } else {
                start = ExcelSheets.date(row.get("startDate"));
                if (start == null) {
                    check.field(row, "startDate", FieldErrorCode.INVALID_DATE);
                }
            }
            checked.add(new Checked(row, code, check.text(row, "nameKh", true, 200),
                    check.text(row, "nameLatin", false, 200), check.gender(row, "gender", false),
                    check.pastDate(row, "dateOfBirth", false, today), check.phone(row, "phone"), position, start));
        }
        return checked;
    }

    private int write(List<Checked> checked, long schoolId, JobContext context) {
        for (Checked c : checked) {
                GeneratedKeyHolder keys = new GeneratedKeyHolder();
                jdbc.sql("""
                                insert into staff (registered_school_id, staff_code, name_kh, name_latin, gender,
                                                   date_of_birth, phone)
                                values (?, ?, ?, ?, ?, ?, ?)""")
                        .param(schoolId).param(c.code()).param(c.nameKh()).param(c.nameLatin()).param(c.gender())
                        .param(c.dob()).param(c.phone())
                        .update(keys, "id");
                long staffId = keys.getKeyAs(Number.class).longValue();
                jdbc.sql("insert into school_staff (school_id, staff_id, position, start_date) values (?, ?, ?, ?)")
                        .param(schoolId).param(staffId).param(c.position()).param(c.startDate()).update();
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("staffCode", c.code());
                data.put("nameKh", c.nameKh());
                data.put("position", c.position());
                audit.record(new AuditEntry("INSERT", "staff", staffId, schoolId, null, data,
                        "IMPORT job " + context.id()));
        }
        return checked.size();
    }

    private static String position(String value) {
        String v = value.trim();
        String upper = v.toUpperCase(Locale.ROOT);
        if (StaffService.POSITIONS.contains(upper)) {
            return upper;
        }
        return POSITIONS.get(v);
    }
}
