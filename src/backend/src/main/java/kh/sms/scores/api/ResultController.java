package kh.sms.scores.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import kh.sms.scores.application.PublicationService;
import kh.sms.scores.application.PublicationService.Comment;
import kh.sms.scores.application.PublicationService.Publication;
import kh.sms.scores.application.ReportBookPdfService;
import kh.sms.scores.application.ReportBookPdfService.StudentPdf;
import kh.sms.scores.application.ReportBookService;
import kh.sms.scores.application.ReportBookService.ReportBook;
import kh.sms.scores.application.ReportBookService.ResultSummary;
import kh.sms.scores.application.ResultService;
import kh.sms.scores.application.ResultService.Queued;
import kh.sms.scores.application.ResultService.RankingList;
import kh.sms.scores.application.ResultService.ResultType;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 성적 계산·석차 API.
 * Result calculation (background job), the class ranking list, publishing, the teacher comment, a student's results
 * report book data and report book PDFs (API §9.13).
 */
// req: FR-RES-001..005, API-RES-01..09
@Tag(name = "16 Results", description = "Calculate averages, ranks and mentions (job); class ranking list (API-RES)")
@RestController
@RequestMapping("/api/v1")
public class ResultController {

    /**
     * 계산 요청.
     * What to calculate.
     *
     * @param resultType         PERIOD, SEMESTER or YEAR
     * @param assessmentPeriodId period (PERIOD)
     * @param semesterId         semester (SEMESTER)
     * @param academicYearId     year (YEAR, school-wide)
     * @param confirmRepublish   the result is published: calculate it again anyway (it is withdrawn until
     *                           published again)
     */
    public record CalculateRequest(@NotNull ResultType resultType, Long assessmentPeriodId, Long semesterId,
            Long academicYearId, Boolean confirmRepublish) {

        boolean confirmed() {
            return Boolean.TRUE.equals(confirmRepublish);
        }
    }

    /**
     * 공개 요청.
     * What to publish.
     *
     * @param resultType         PERIOD, SEMESTER or YEAR
     * @param assessmentPeriodId period (PERIOD)
     * @param semesterId         semester (SEMESTER)
     */
    public record PublishRequest(@NotNull ResultType resultType, Long assessmentPeriodId, Long semesterId) {
    }

    /**
     * 담임 의견.
     * The comment; blank clears it.
     *
     * @param teacherComment comment
     */
    public record CommentRequest(@Size(max = 1000) String teacherComment) {
    }

    private final ResultService results;
    private final PublicationService publications;
    private final ReportBookService books;
    private final ReportBookPdfService pdfs;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param results      result service
     * @param publications publishing and comments
     * @param books        a student's results and report books
     * @param pdfs         report book PDFs
     */
    public ResultController(ResultService results, PublicationService publications, ReportBookService books,
            ReportBookPdfService pdfs) {
        this.results = results;
        this.publications = publications;
        this.books = books;
        this.pdfs = pdfs;
    }

    /**
     * 학급 성적 계산 (작업).
     * Calculates one class's results as a job.
     *
     * @param classId class
     * @param body    request
     * @return 202 with the job
     */
    // req: API-RES-01
    @PostMapping("/classes/{classId}/results/calculate")
    public ResponseEntity<Queued> calculateClass(@PathVariable long classId, @Valid @RequestBody CalculateRequest body) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(results.startClass(classId, body.resultType(),
                body.assessmentPeriodId(), body.semesterId(), body.confirmed()));
    }

    /**
     * 학교 전체 성적 계산 (작업, 학교당 1개).
     * Calculates every class of the school as one job; one calculation per school at a time.
     *
     * @param schoolId school
     * @param body     request
     * @return 202 with the job
     */
    // req: API-RES-02
    @PostMapping("/schools/{schoolId}/results/calculate")
    public ResponseEntity<Queued> calculateSchool(@PathVariable long schoolId,
            @Valid @RequestBody CalculateRequest body) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(results.startSchool(schoolId, body.resultType(),
                body.assessmentPeriodId(), body.semesterId(), body.academicYearId(), body.confirmed()));
    }

    /**
     * 학급 석차표.
     * Ranking list of a class.
     *
     * @param classId            class
     * @param resultType         PERIOD, SEMESTER or YEAR
     * @param assessmentPeriodId period (PERIOD)
     * @param semesterId         semester (SEMESTER)
     * @return the list
     */
    // req: API-RES-03
    @GetMapping("/classes/{classId}/results")
    public RankingList ranking(@PathVariable long classId, @RequestParam ResultType resultType,
            @RequestParam(required = false) Long assessmentPeriodId, @RequestParam(required = false) Long semesterId) {
        return results.ranking(classId, resultType, assessmentPeriodId, semesterId);
    }

    /**
     * 학급 성적 공개.
     * Publishes a class's result to its families.
     *
     * @param classId class
     * @param body    request
     * @return the publication
     */
    // req: API-RES-04
    @PostMapping("/classes/{classId}/results/publish")
    public Publication publish(@PathVariable long classId, @Valid @RequestBody PublishRequest body) {
        return publications.publish(classId, body.resultType(), body.assessmentPeriodId(), body.semesterId());
    }

    /**
     * 담임 의견 (공개 전까지).
     * The homeroom teacher's comment on a student's result, until it is published.
     *
     * @param resultId result
     * @param body     comment
     * @return the saved comment
     */
    // req: API-RES-07
    @PatchMapping("/student-results/{resultId}/comment")
    public Comment comment(@PathVariable long resultId, @Valid @RequestBody CommentRequest body) {
        return publications.comment(resultId, body.teacherComment());
    }

    /**
     * 학생의 학년도 결과.
     * A student's results of a year (families: published only).
     *
     * @param studentId      student
     * @param academicYearId year
     * @return the results
     */
    // req: API-RES-05
    @GetMapping("/students/{studentId}/results")
    public List<ResultSummary> studentResults(@PathVariable long studentId, @RequestParam long academicYearId) {
        return books.results(studentId, academicYearId);
    }

    /**
     * 성적표 데이터.
     * Report book data of one of the student's results (families: published only, else 404).
     *
     * @param studentId          student
     * @param academicYearId     year
     * @param resultType         PERIOD, SEMESTER or YEAR
     * @param assessmentPeriodId period (PERIOD)
     * @param semesterId         semester (SEMESTER)
     * @return the report book
     */
    // req: API-RES-06
    @GetMapping("/students/{studentId}/report-book")
    public ReportBook reportBook(@PathVariable long studentId, @RequestParam long academicYearId,
            @RequestParam ResultType resultType, @RequestParam(required = false) Long assessmentPeriodId,
            @RequestParam(required = false) Long semesterId) {
        return books.reportBook(studentId, academicYearId, resultType, assessmentPeriodId, semesterId);
    }

    /**
     * 학생 성적표 PDF.
     * One student's report book PDF (published results): 200 with a download link when it is stored, else 202
     * with the job that makes it (ask again when the job has finished).
     *
     * @param studentId          student
     * @param academicYearId     year
     * @param resultType         PERIOD, SEMESTER or YEAR
     * @param assessmentPeriodId period (PERIOD)
     * @param semesterId         semester (SEMESTER)
     * @return READY or PENDING
     */
    // req: API-RES-09
    @GetMapping("/students/{studentId}/report-book/pdf")
    public ResponseEntity<StudentPdf> reportBookPdf(@PathVariable long studentId, @RequestParam long academicYearId,
            @RequestParam ResultType resultType, @RequestParam(required = false) Long assessmentPeriodId,
            @RequestParam(required = false) Long semesterId) {
        StudentPdf pdf = pdfs.studentPdf(studentId, academicYearId, resultType, assessmentPeriodId, semesterId);
        return ResponseEntity.status("READY".equals(pdf.status()) ? HttpStatus.OK : HttpStatus.ACCEPTED)
                .cacheControl(CacheControl.noStore()).body(pdf);
    }

    /**
     * 학급 전체 성적표 PDF (작업).
     * Report books of the whole class in one PDF, as a job; the job's file is the PDF.
     *
     * @param classId class
     * @param body    which result
     * @return 202 with the job
     */
    // req: API-RES-08
    @PostMapping("/classes/{classId}/report-books/pdf")
    public ResponseEntity<Queued> classReportBooks(@PathVariable long classId,
            @Valid @RequestBody PublishRequest body) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(pdfs.classPdf(classId, body.resultType(),
                body.assessmentPeriodId(), body.semesterId()));
    }
}
