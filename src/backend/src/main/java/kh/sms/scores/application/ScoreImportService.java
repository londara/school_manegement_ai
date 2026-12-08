package kh.sms.scores.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
import kh.sms.scores.application.ResultService.Queued;
import kh.sms.scores.application.ScoreService.Entry;
import kh.sms.scores.application.ScoreService.ImportTarget;
import kh.sms.scores.application.ScoreService.RowProblem;
import kh.sms.scores.application.ScoreService.Sheet;
import kh.sms.scores.application.ScoreService.SheetRow;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.i18n.MessageResolver;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 성적 엑셀 가져오기 (작업): 학급·시험·과목 양식(학생 목록 포함), 저장과 같은 검사, 오류 보고서.
 * Excel score import as a background job: a template per class, test and subject with the students listed (and
 * their current scores, so the template round-trips), the same row checks as a save (API-SCO-02, shared
 * {@link ScoreService#check}), all or nothing with a row-by-row error report.
 * <p>
 * A row with neither a score nor an absent mark keeps the student's current value; students not in the file keep
 * theirs too (clearing a score is done on the screen).
 */
// req: FR-SCO-003, API-SCO-05, S4-T08
@Service
public class ScoreImportService implements JobHandler {

    static final String TYPE = "SCORE_IMPORT";

    /** 양식 열. Template columns (the name is for the reader only). */
    public static final List<Column> COLUMNS = List.of(
            new Column("studentCode", "អត្តលេខសិស្ស", "Student ID", true),
            new Column("nameKh", "ឈ្មោះ", "Name", false),
            new Column("score", "ពិន្ទុ", "Score", false),
            new Column("isAbsent", "អវត្តមាន (X)", "Absent (X)", false));

    /** Absent column values that mean "not absent"; any other mark means absent. */
    private static final Set<String> NOT_ABSENT = Set.of("0", "NO", "N", "FALSE", "ទេ");

    /**
     * 작업 입력.
     * Job input.
     *
     * @param fileId    uploaded file
     * @param classId   class
     * @param periodId  test period
     * @param subjectId subject
     */
    public record Payload(long fileId, long classId, long periodId, long subjectId) {
    }

    private final JdbcClient jdbc;
    private final ScoreService scores;
    private final JobQueue jobs;
    private final FileService files;
    private final MessageResolver messages;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readOnly;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc         JDBC client
     * @param scores       score sheets
     * @param jobs         job queue
     * @param files        files
     * @param messages     messages
     * @param transactions transaction manager
     */
    public ScoreImportService(JdbcClient jdbc, ScoreService scores, JobQueue jobs, FileService files,
            MessageResolver messages, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.scores = scores;
        this.jobs = jobs;
        this.files = files;
        this.messages = messages;
        this.transaction = new TransactionTemplate(transactions);
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
    }

    @Override
    public String type() {
        return TYPE;
    }

    /**
     * 양식: 학급 학생과 현재 점수, 도움말 (만점, 소수 자리).
     * The template of one sheet: the students on it with their current score or absent mark, and help lines
     * with the class, test, subject, max and decimals. Who may see the sheet may download it.
     *
     * @param classId   class
     * @param periodId  test period
     * @param subjectId subject
     * @return xlsx bytes
     */
    // req: API-SCO-05
    @Transactional(readOnly = true)
    public byte[] template(long classId, long periodId, long subjectId) {
        Sheet sheet = scores.sheet(classId, periodId, subjectId);
        List<List<String>> rows = new ArrayList<>();
        for (SheetRow r : sheet.students()) {
            List<String> row = new ArrayList<>();
            row.add(r.studentCode());
            row.add(r.nameKh());
            row.add(r.score() == null ? null : r.score().stripTrailingZeros().toPlainString());
            row.add(r.isAbsent() ? "X" : null);
            rows.add(row);
        }
        String max = sheet.maxScore().stripTrailingZeros().toPlainString();
        return ExcelSheets.template("Scores", COLUMNS, rows, List.of(
                sheet.className() + " · " + sheet.periodNameKh() + " · " + sheet.subjectNameKh(),
                sheet.className() + " · " + sheet.periodNameEn() + " · " + sheet.subjectNameEn(),
                "ពិន្ទុពេញ " + KhmerDigits.toKhmer(max) + " · ខ្ទង់ទសភាគមិនលើសពី "
                        + KhmerDigits.toKhmer(String.valueOf(sheet.decimals())),
                "Max score " + max + " · at most " + sheet.decimals() + " decimals",
                "ជួរទី១ ជាចំណងជើង — កុំកែប្រែ។ សិស្សអវត្តមាន: សរសេរ X ក្នុងជួរឈរ «អវត្តមាន» ហើយទុកពិន្ទុទទេ។",
                "Row 1 is the heading — do not change it. Absent student: write X in the Absent column, leave the "
                        + "score empty.",
                "ជួរដែលគ្មានពិន្ទុ និងគ្មាន X រក្សាពិន្ទុបច្ចុប្បន្ន។ ការលុបពិន្ទុ ធ្វើនៅលើអេក្រង់។",
                "A row with no score and no X keeps the current score. Clearing a score is done on the screen."));
    }

    /**
     * 가져오기 대기열: 저장과 같은 권한·잠금 확인, 본인 업로드.
     * Queues an import after the same checks as a save (permission, lock, assigned subject); the file must be
     * the caller's own upload.
     *
     * @param classId   class
     * @param periodId  test period
     * @param subjectId subject
     * @param fileId    uploaded file
     * @return the job
     */
    // req: API-SCO-05
    @Transactional
    public Queued start(long classId, long periodId, long subjectId, long fileId) {
        long schoolId = scores.checkImport(classId, periodId, subjectId);
        ImportRows.requireOwnUpload(jdbc, fileId);
        return new Queued(String.valueOf(jobs.enqueue(TYPE, schoolId,
                new Payload(fileId, classId, periodId, subjectId))));
    }

    @Override
    public JobResult run(JobContext context) {
        // A retry after the write committed must not import twice (ADR-007 #3).
        Map<String, Object> done = context.recordedResult();
        if (done != null) {
            return JobResult.of(done);
        }
        Payload p = context.payload(Payload.class);
        byte[] content = files.readForJob(p.fileId(), context.requestedBy());
        List<DataRow> rows = ExcelSheets.read(content, COLUMNS);
        if (rows.isEmpty()) {
            throw new JobFailure(ErrorCode.IMPORT_TEMPLATE_INVALID);
        }
        Locale locale = readOnly.execute(s -> ImportRows.localeOf(jdbc, context.requestedBy()));
        ImportTarget target = readOnly.execute(s -> scores.importTarget(p.classId(), p.periodId(), p.subjectId()));
        boolean khmer = KhmerDigits.isKhmer(locale);
        if (target.locked()) {
            throw locked(target, khmer);
        }
        ImportRows check = new ImportRows(messages, locale);
        List<Entry> entries = new ArrayList<>();
        List<DataRow> entryRows = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (DataRow row : rows) {
            String code = row.get("studentCode") == null ? null : KhmerDigits.toWestern(row.get("studentCode")).trim();
            Long enrollment = code == null ? null : target.enrollments().get(code);
            if (code == null) {
                check.field(row, "studentCode", FieldErrorCode.REQUIRED);
                continue;
            }
            if (enrollment == null || !seen.add(code)) {
                check.field(row, "studentCode", FieldErrorCode.INVALID_VALUE);
                continue;
            }
            boolean absent = absent(row.get("isAbsent"));
            BigDecimal score = null;
            if (row.get("score") != null) {
                try {
                    score = new BigDecimal(KhmerDigits.toWestern(row.get("score")).trim().replace(',', '.'));
                } catch (NumberFormatException e) {
                    check.field(row, "score", FieldErrorCode.INVALID_FORMAT);
                    continue;
                }
            }
            if (score == null && !absent) {
                continue; // nothing in the row: the current value stays
            }
            entries.add(new Entry(enrollment, score, absent));
            entryRows.add(row);
        }
        String subject = khmer ? target.subjectNameKh() : target.subjectNameEn();
        for (RowProblem problem : ScoreService.check(entries, target.maxScore(), target.decimals())) {
            check.error(entryRows.get(problem.index()), problem.code(), switch (problem.code()) {
                case SCORE_OUT_OF_RANGE -> Map.of("subject", subject,
                        "max", target.maxScore().stripTrailingZeros().toPlainString());
                case SCORE_TOO_MANY_DECIMALS -> Map.of("n", target.decimals());
                default -> Map.of();
            });
        }
        check.failIfAny(COLUMNS, rows, files, target.schoolId(), context.requestedBy(),
                "score-import-errors-" + context.id() + ".xlsx");

        Map<Long, Entry> sheet = new LinkedHashMap<>(target.current());
        entries.forEach(e -> sheet.put(e.enrollmentId(), e));
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("rows", entries.size());
        summary.put("scores", entries.stream().filter(e -> !e.isAbsent()).count());
        summary.put("absent", entries.stream().filter(Entry::isAbsent).count());
        try {
            transaction.execute(s -> {
                scores.writeImport(target, List.copyOf(sheet.values()), context.requestedBy(),
                        "IMPORT job " + context.id());
                context.recordResult(summary);
                return null;
            });
        } catch (DataAccessException e) {
            // the database trigger (V70): the test was locked for the school while the job ran
            if (String.valueOf(e.getMessage()).contains("PERIOD_LOCKED")) {
                throw locked(target, khmer);
            }
            throw e;
        }
        return JobResult.of(summary);
    }

    private static JobFailure locked(ImportTarget target, boolean khmer) {
        return new JobFailure(ErrorCode.PERIOD_LOCKED,
                Map.of("period", khmer ? target.periodNameKh() : target.periodNameEn()), null, null);
    }

    /** An absent mark: any value except an empty cell or 0 / no / false / ទេ. */
    static boolean absent(String value) {
        return value != null && !value.isBlank() && !NOT_ABSENT.contains(value.trim().toUpperCase(Locale.ROOT));
    }
}
