package kh.sms.scores.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kh.sms.jobs.FileService;
import kh.sms.jobs.FileService.DownloadLink;
import kh.sms.jobs.FileService.StoredFile;
import kh.sms.jobs.JobContext;
import kh.sms.jobs.JobFailure;
import kh.sms.jobs.JobHandler;
import kh.sms.jobs.JobQueue;
import kh.sms.jobs.JobResult;
import kh.sms.scores.application.ReportBookService.Allowed;
import kh.sms.scores.application.ReportBookService.Found;
import kh.sms.scores.application.ReportBookService.ReportBook;
import kh.sms.scores.application.ResultService.ClassInfo;
import kh.sms.scores.application.ResultService.Queued;
import kh.sms.scores.application.ResultService.ResultType;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.pdf.PdfRenderer;
import kh.sms.shared.redis.FastStore;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 성적표 PDF (학생 1명: 한 번 만들어 보관, 학급 전체: 작업 1개, ADR-009).
 * Report book PDFs. One student's PDF (API-RES-09) is made once by a job, stored ({@code report_book_files}) and
 * then served from storage to staff and family alike; only published results get one, and a new calculation
 * removes it (S5-T04). A whole class (API-RES-08, staff only) is one job and one PDF with a page per student, in
 * class-list order; it may be unpublished (to check and sign before publishing) and is kept like other job files.
 * Rendering happens outside any transaction (RA-3-02); downloads are 15-minute links (ADR-004 #8).
 */
// req: FR-RES-004, API-RES-08, API-RES-09, ADR-009, S5-T06
@Service
public class ReportBookPdfService implements JobHandler {

    static final String TYPE = "REPORT_BOOK_PDF";
    /** How long a request remembers the job it queued for the same student PDF. */
    static final Duration PENDING_TTL = Duration.ofMinutes(10);

    /**
     * 작업 입력.
     * Job payload: one student's result, or a whole class.
     *
     * @param resultId   the student's result (one student)
     * @param classId    the class (whole class)
     * @param resultType type
     * @param periodId   period (PERIOD)
     * @param semesterId semester (SEMESTER)
     * @param yearId     year
     */
    public record Payload(Long resultId, Long classId, ResultType resultType, Long periodId, Long semesterId,
            long yearId) {
    }

    /**
     * 학생 PDF 상태.
     * A student's PDF: READY with a download link, or PENDING with the job making it.
     *
     * @param status READY or PENDING
     * @param link   download link (READY)
     * @param jobId  job (PENDING)
     */
    public record StudentPdf(String status, DownloadLink link, String jobId) {
    }

    private final JdbcClient jdbc;
    private final ReportBookService books;
    private final ResultService results;
    private final FileService files;
    private final JobQueue jobs;
    private final FastStore store;
    private final PdfRenderer renderer;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readOnly;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc         JDBC client
     * @param books        report book data and access
     * @param results      result service (class)
     * @param files        file storage
     * @param jobs         job queue
     * @param store        Redis (pending student PDFs)
     * @param renderer     HTML → PDF
     * @param transactions transaction manager (short transactions around the render)
     */
    public ReportBookPdfService(JdbcClient jdbc, ReportBookService books, ResultService results, FileService files,
            JobQueue jobs, FastStore store, PdfRenderer renderer, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.books = books;
        this.results = results;
        this.files = files;
        this.jobs = jobs;
        this.store = store;
        this.renderer = renderer;
        this.transaction = new TransactionTemplate(transactions);
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
    }

    @Override
    public String type() {
        return TYPE;
    }

    // ---------------------------------------------------------------------------------------------
    // Requests
    // ---------------------------------------------------------------------------------------------

    /**
     * 학생 성적표 PDF: 있으면 링크, 없으면 작업.
     * One student's report book PDF: a download link when it exists, else the job that makes it (one per user
     * and result while it runs). Published results only, for staff and family alike.
     *
     * @param studentId  student
     * @param yearId     year
     * @param type       type
     * @param periodId   period (PERIOD)
     * @param semesterId semester (SEMESTER)
     * @return READY with a link, or PENDING with the job
     */
    // req: API-RES-09
    @Transactional
    public StudentPdf studentPdf(long studentId, long yearId, ResultType type, Long periodId, Long semesterId) {
        Long period = type == ResultType.PERIOD ? periodId : null;
        Long semester = type == ResultType.SEMESTER ? semesterId : null;
        Allowed allowed = books.allowed(studentId, yearId, type, period, semester);
        Found found = allowed.found();
        if (found.publishedAt() == null) {
            throw new ApiException(ErrorCode.RESULT_NOT_PUBLISHED);
        }
        Long fileId = storedFile(found, type, period, semester);
        if (fileId != null) {
            return new StudentPdf("READY", files.linkChecked(fileId), null);
        }
        CurrentUser user = CurrentUsers.require();
        String key = "reportbook:pdf:" + found.id() + ":" + user.userId();
        String pending = store.get(key).orElse(null);
        // reuse the job only while it is still working: a finished one whose file is not linked (the result was
        // calculated and published again meanwhile) must not be answered again and again (S5-T13 review)
        String status = pending == null ? null : jobs.get(Long.parseLong(pending)).status();
        if ("QUEUED".equals(status) || "RUNNING".equals(status)) {
            return new StudentPdf("PENDING", null, pending);
        }
        long jobId = jobs.enqueue(TYPE, found.schoolId(),
                new Payload(found.id(), null, type, period, semester, found.yearId()));
        store.put(key, String.valueOf(jobId), PENDING_TTL);
        return new StudentPdf("PENDING", null, String.valueOf(jobId));
    }

    /**
     * 학급 전체 성적표 PDF (작업).
     * Report books of a whole class in one PDF, as a job (staff of the school).
     *
     * @param classId    class
     * @param type       type
     * @param periodId   period (PERIOD)
     * @param semesterId semester (SEMESTER)
     * @return the job
     */
    // req: API-RES-08
    @Transactional
    public Queued classPdf(long classId, ResultType type, Long periodId, Long semesterId) {
        ClassInfo cls = results.classInfo(classId);
        if (!books.staffSees(CurrentUsers.require(), cls.schoolId())) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
        Long period = type == ResultType.PERIOD ? periodId : null;
        Long semester = type == ResultType.SEMESTER ? semesterId : null;
        results.neededPeriods(cls.yearId(), type, period, semester);   // validates the period / semester
        if (classResults(cls, type, period, semester).isEmpty()) {
            throw new ApiException(ErrorCode.RESULTS_NOT_CALCULATED);
        }
        long jobId = jobs.enqueue(TYPE, cls.schoolId(), new Payload(null, cls.id(), type, period, semester,
                cls.yearId()));
        return new Queued(String.valueOf(jobId));
    }

    // ---------------------------------------------------------------------------------------------
    // Job
    // ---------------------------------------------------------------------------------------------

    @Override
    public JobResult run(JobContext context) {
        Payload p = context.payload(Payload.class);
        return p.resultId() != null ? student(context, p) : wholeClass(context, p);
    }

    private JobResult student(JobContext context, Payload p) {
        Found found = readOnly.execute(s -> books.byId(p.resultId(), p.yearId()));
        if (found.publishedAt() == null) {
            throw new JobFailure(ErrorCode.RESULT_NOT_PUBLISHED);   // calculated again meanwhile
        }
        Long existing = readOnly.execute(s -> storedFile(found, p.resultType(), p.periodId(), p.semesterId()));
        if (existing != null) {
            return new JobResult(Map.of("students", 1), existing);
        }
        ReportBook book = readOnly.execute(s -> books.bookOf(found, p.resultType(), p.periodId(), p.semesterId()));
        context.progress(30, "RENDER");
        byte[] pdf = renderer.render(ReportBookHtml.document(List.of(book)));
        context.progress(90, "STORE");
        // the bytes go to storage outside the transaction (RA-3-02); only the short link step below holds one
        long id = Long.parseLong(files.saveReportBook(pdf, "report-book-" + book.studentCode() + ".pdf",
                found.schoolId(), context.requestedBy()).id());
        Long fileId = transaction.execute(s -> {
            // still the same published result? The row is locked, as the recalculation locks it first (S5-T13): a
            // recalculation running now has either finished (the row is gone) or waits until this link is in place
            // and then removes it with the others.
            boolean current = !jdbc.sql("""
                            select id from student_results where academic_year_id = ? and id = ? and published_at = ?
                            for update""")
                    .param(found.yearId()).param(found.id()).param(found.publishedAt()).query(Long.class).list().isEmpty();
            // two jobs for the same book (two users at once): the second finds the first's link (no unique error)
            int added = !current ? 0 : jdbc.sql("""
                            insert into report_book_files (academic_year_id, school_id, enrollment_id, result_type,
                                                           assessment_period_id, semester_id, file_id)
                            select ?, ?, ?, ?, ?, ?, ? where not exists (
                                select 1 from report_book_files where enrollment_id = ? and result_type = ?
                                  and assessment_period_id is not distinct from ? and semester_id is not distinct from ?)
                            on conflict do nothing""")
                    .param(found.yearId()).param(found.schoolId()).param(found.enrollmentId())
                    .param(p.resultType().name()).param(p.periodId()).param(p.semesterId()).param(id)
                    .param(found.enrollmentId()).param(p.resultType().name()).param(p.periodId()).param(p.semesterId())
                    .update();
            if (added == 0) {
                // not kept: the result changed, or another job stored the same book first
                jdbc.sql("update files set expires_at = current_timestamp where id = ?").param(id).update();
                return current ? storedFile(found, p.resultType(), p.periodId(), p.semesterId()) : null;
            }
            return id;
        });
        if (fileId == null) {
            throw new JobFailure(ErrorCode.RESULT_NOT_PUBLISHED);
        }
        return new JobResult(Map.of("students", 1), fileId);
    }

    private JobResult wholeClass(JobContext context, Payload p) {
        ClassInfo cls = readOnly.execute(s -> results.classInfo(p.classId()));
        List<ReportBook> list = readOnly.execute(s -> {
            List<ReportBook> out = new ArrayList<>();
            for (long id : classResults(cls, p.resultType(), p.periodId(), p.semesterId())) {
                out.add(books.bookOf(books.byId(id, cls.yearId()), p.resultType(), p.periodId(), p.semesterId()));
            }
            return out;
        });
        if (list.isEmpty()) {
            throw new JobFailure(ErrorCode.RESULTS_NOT_CALCULATED);
        }
        context.progress(40, "RENDER");
        byte[] pdf = renderer.render(ReportBookHtml.document(list));
        context.progress(90, "STORE");
        // stored outside a transaction: FileService records it in a short one of its own (RA-3-02)
        StoredFile file = files.saveGenerated(pdf, "report-books-" + cls.name() + ".pdf", "application/pdf", "EXPORT",
                cls.schoolId(), context.requestedBy());
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("students", list.size());
        summary.put("className", cls.name());
        return new JobResult(summary, Long.parseLong(file.id()));
    }

    /** The class's results of that kind in class-list order (ix_student_results_class). */
    private List<Long> classResults(ClassInfo cls, ResultType type, Long period, Long semester) {
        return jdbc.sql("""
                        select r.id from student_results r
                        join enrollments e on e.id = r.enrollment_id
                        join students s on s.id = e.student_id
                        where r.academic_year_id = ? and r.class_id = ? and r.result_type = ?
                          and r.assessment_period_id is not distinct from ? and r.semester_id is not distinct from ?
                        order by s.name_kh, s.id""")
                .param(cls.yearId()).param(cls.id()).param(type.name()).param(period).param(semester)
                .query(Long.class).list();
    }

    /** The stored PDF of the student's result (uq_report_book_files starts with enrollment_id). */
    private Long storedFile(Found found, ResultType type, Long period, Long semester) {
        return jdbc.sql("""
                        select file_id from report_book_files
                        where enrollment_id = ? and result_type = ? and assessment_period_id is not distinct from ?
                          and semester_id is not distinct from ?""")
                .param(found.enrollmentId()).param(type.name()).param(period).param(semester)
                .query(Long.class).optional().orElse(null);
    }
}
