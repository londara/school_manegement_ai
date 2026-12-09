package kh.sms.family.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import kh.sms.family.application.FamilyService;
import kh.sms.family.application.FamilyService.Child;
import kh.sms.family.application.FamilyService.Month;
import kh.sms.family.application.FamilyService.StudentHome;
import kh.sms.family.application.FamilyService.Summary;
import kh.sms.scores.application.ReportBookService.ReportBook;
import kh.sms.scores.application.ReportBookService.ResultSummary;
import kh.sms.scores.application.ResultService.ResultType;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 보호자·학생 셀프서비스 API.
 * Parent and student self-service (API §9.14): my children, a child's summary, attendance by month and the
 * published report book; the student's own home. Answers are {@code private, no-cache} with an ETag, so a phone
 * asks again cheaply and gets 304 when nothing changed (see {@link FamilyEtagConfig}).
 */
// req: FR-PAR-002, FR-PAR-003, API-PAR-01..05
@Tag(name = "17 Family", description = "Parent and student self-service: children, summary, attendance, report book")
@RestController
@RequestMapping("/api/v1/me")
public class FamilyController {

    private static final CacheControl PRIVATE = CacheControl.noCache().cachePrivate();

    private final FamilyService family;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param family family service
     */
    public FamilyController(FamilyService family) {
        this.family = family;
    }

    /**
     * 내 자녀 목록.
     * My children (parents).
     *
     * @return children with their current class
     */
    // req: API-PAR-01
    @GetMapping("/children")
    public ResponseEntity<List<Child>> children() {
        return ResponseEntity.ok().cacheControl(PRIVATE).body(family.children());
    }

    /**
     * 자녀 요약.
     * One child's summary: class, this month's absences, latest published result.
     *
     * @param studentId student
     * @return the summary
     */
    // req: API-PAR-02
    @GetMapping("/children/{studentId}/summary")
    public ResponseEntity<Summary> summary(@PathVariable long studentId) {
        return ResponseEntity.ok().cacheControl(PRIVATE).body(family.summary(studentId));
    }

    /**
     * 자녀 월간 출결.
     * One child's attendance for a month.
     *
     * @param studentId student
     * @param month     yyyy-MM (default: this month)
     * @return days with a record and totals
     */
    // req: API-PAR-03
    @GetMapping("/children/{studentId}/attendance")
    public ResponseEntity<Month> attendance(@PathVariable long studentId,
            @RequestParam(required = false) String month) {
        return ResponseEntity.ok().cacheControl(PRIVATE).body(family.attendance(studentId, month));
    }

    /**
     * 자녀의 공개된 결과 목록.
     * One child's published results of a year (default: the year of the current class).
     *
     * @param studentId      student
     * @param academicYearId year (optional)
     * @return published results
     */
    // req: API-PAR-04, S5-T10
    @GetMapping("/children/{studentId}/results")
    public ResponseEntity<List<ResultSummary>> results(@PathVariable long studentId,
            @RequestParam(required = false) Long academicYearId) {
        return ResponseEntity.ok().cacheControl(PRIVATE).body(family.results(studentId, academicYearId));
    }

    /**
     * 자녀 성적표 (공개분만).
     * One child's published report book.
     *
     * @param studentId          student
     * @param academicYearId     year
     * @param resultType         PERIOD, SEMESTER or YEAR
     * @param assessmentPeriodId period (PERIOD)
     * @param semesterId         semester (SEMESTER)
     * @return the report book
     */
    // req: API-PAR-04
    @GetMapping("/children/{studentId}/report-book")
    public ResponseEntity<ReportBook> reportBook(@PathVariable long studentId, @RequestParam long academicYearId,
            @RequestParam ResultType resultType, @RequestParam(required = false) Long assessmentPeriodId,
            @RequestParam(required = false) Long semesterId) {
        return ResponseEntity.ok().cacheControl(PRIVATE)
                .body(family.reportBook(studentId, academicYearId, resultType, assessmentPeriodId, semesterId));
    }

    /**
     * 학생 본인 화면.
     * The student's own home (summary and this year's published results).
     *
     * @return the home
     */
    // req: API-PAR-05
    @GetMapping("/student")
    public ResponseEntity<StudentHome> student() {
        return ResponseEntity.ok().cacheControl(PRIVATE).body(family.student());
    }
}
