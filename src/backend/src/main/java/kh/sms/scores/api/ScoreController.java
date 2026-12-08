package kh.sms.scores.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import kh.sms.scores.application.PeriodLockService;
import kh.sms.scores.application.PeriodLockService.PeriodLock;
import kh.sms.jobs.XlsxUploadCheck;
import kh.sms.scores.application.ResultService.Queued;
import kh.sms.scores.application.ScoreImportService;
import kh.sms.scores.application.ScoreService;
import kh.sms.scores.application.ScoreService.Entry;
import kh.sms.scores.application.ScoreService.Overview;
import kh.sms.scores.application.ScoreService.SchoolOverview;
import kh.sms.scores.application.ScoreService.Sheet;
import kh.sms.scores.application.ScoreService.StudentScores;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 성적 API.
 * Score endpoints (API §9.12) and the per-school period lock (API-CAL-06/07). Never cached while being entered.
 */
// req: FR-SCO-001..005, API-SCO-01..05, API-CAL-06/07
@Tag(name = "15 Scores", description = "Score sheet per class, period and subject; completion overview; a student's "
        + "scores; lock / unlock a test period for a school (API-SCO, API-CAL-06/07)")
@RestController
@RequestMapping("/api/v1")
public class ScoreController {

    /**
     * 학생 1명의 점수 또는 결시.
     * One student's score, or absent.
     *
     * @param enrollmentId enrollment from the sheet
     * @param score        score (at most 2 decimals), or empty when absent
     * @param isAbsent     absent from the test
     */
    public record ScoreRow(@NotNull Long enrollmentId, BigDecimal score, Boolean isAbsent) {
    }

    /**
     * 성적표 저장 요청 (성적표 전체).
     * Save request: the whole sheet. Students of the sheet not sent lose their score.
     *
     * @param version version from the sheet (required once the sheet was saved)
     * @param scores  scores
     */
    public record SaveRequest(Integer version, @NotNull @Size(max = 200) List<@Valid ScoreRow> scores) {
    }

    /**
     * 엑셀 가져오기 요청.
     * Excel import request.
     *
     * @param fileId             uploaded file
     * @param assessmentPeriodId test period
     * @param subjectId          subject
     */
    public record ImportRequest(@NotNull Long fileId, @NotNull Long assessmentPeriodId, @NotNull Long subjectId) {
    }

    /**
     * 잠금 해제 요청.
     * Unlock request.
     *
     * @param reason why (required, audited)
     */
    public record UnlockRequest(String reason) {
    }

    private final ScoreService scores;
    private final PeriodLockService locks;
    private final ScoreImportService imports;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param scores  score service
     * @param locks   lock service
     * @param imports Excel score import
     */
    public ScoreController(ScoreService scores, PeriodLockService locks, ScoreImportService imports) {
        this.scores = scores;
        this.locks = locks;
        this.imports = imports;
    }

    /**
     * 성적표.
     * The score sheet of a class for one period and subject.
     *
     * @param classId            class
     * @param assessmentPeriodId period
     * @param subjectId          subject
     * @return the sheet
     */
    // req: API-SCO-01
    @GetMapping("/classes/{classId}/scores")
    public Sheet sheet(@PathVariable long classId, @RequestParam long assessmentPeriodId,
            @RequestParam long subjectId) {
        return scores.sheet(classId, assessmentPeriodId, subjectId);
    }

    /**
     * 성적표 저장 (Idempotency-Key 권장).
     * Saves the whole sheet; send an {@code Idempotency-Key} header so a repeated tap on a bad connection is
     * harmless.
     *
     * @param classId            class
     * @param assessmentPeriodId period
     * @param subjectId          subject
     * @param body               request
     * @return the saved sheet
     */
    // req: API-SCO-02
    @PutMapping("/classes/{classId}/scores")
    public Sheet save(@PathVariable long classId, @RequestParam long assessmentPeriodId, @RequestParam long subjectId,
            @Valid @RequestBody SaveRequest body) {
        return scores.save(classId, assessmentPeriodId, subjectId, body.version(), body.scores().stream()
                .map(r -> new Entry(r.enrollmentId(), r.score(), r.isAbsent())).toList());
    }

    /**
     * 학급 완료 현황.
     * Which subjects of a class are complete for a period.
     *
     * @param classId            class
     * @param assessmentPeriodId period
     * @return the overview
     */
    // req: API-SCO-03
    @GetMapping("/classes/{classId}/scores/overview")
    public Overview overview(@PathVariable long classId, @RequestParam long assessmentPeriodId) {
        return scores.overview(classId, assessmentPeriodId);
    }

    /**
     * 학교 완료 현황 (학급별).
     * Which classes of a school have every score of a period (one query for the whole school).
     *
     * @param schoolId           school
     * @param assessmentPeriodId period
     * @return the overview
     */
    // req: API-SCO-03b, FR-SCO-005
    @GetMapping("/schools/{schoolId}/scores/overview")
    public SchoolOverview schoolOverview(@PathVariable long schoolId, @RequestParam long assessmentPeriodId) {
        return scores.schoolOverview(schoolId, assessmentPeriodId);
    }

    /**
     * 학생 학년도 성적.
     * All scores of a student in a year.
     *
     * @param studentId      student
     * @param academicYearId year
     * @return the scores
     */
    // req: API-SCO-04
    @GetMapping("/students/{studentId}/scores")
    public StudentScores student(@PathVariable long studentId, @RequestParam long academicYearId) {
        return scores.student(studentId, academicYearId);
    }

    /**
     * 학교의 기간 잠금.
     * Locks a test period for the school: its score sheets become read-only.
     *
     * @param schoolId school
     * @param periodId period
     * @return the lock state
     */
    // req: API-CAL-06
    @PostMapping("/schools/{schoolId}/assessment-periods/{periodId}/lock")
    public PeriodLock lock(@PathVariable long schoolId, @PathVariable long periodId) {
        return locks.lock(schoolId, periodId);
    }

    /**
     * 학교의 기간 잠금 해제 (사유 필수).
     * Unlocks a test period for the school; the reason is required and audited.
     *
     * @param schoolId school
     * @param periodId period
     * @param body     reason
     * @return the lock state
     */
    // req: API-CAL-07
    @PostMapping("/schools/{schoolId}/assessment-periods/{periodId}/unlock")
    public PeriodLock unlock(@PathVariable long schoolId, @PathVariable long periodId,
            @RequestBody UnlockRequest body) {
        return locks.unlock(schoolId, periodId, body.reason());
    }

    /**
     * 성적 엑셀 양식 (학생 목록과 현재 점수).
     * Excel template of one sheet, with the students and their current scores.
     *
     * @param classId            class
     * @param assessmentPeriodId test period
     * @param subjectId          subject
     * @return the xlsx file
     */
    // req: API-SCO-05
    @GetMapping("/classes/{classId}/scores/import-template")
    public ResponseEntity<byte[]> importTemplate(@PathVariable long classId, @RequestParam long assessmentPeriodId,
            @RequestParam long subjectId) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(XlsxUploadCheck.XLSX))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("score-template-" + classId + "-" + assessmentPeriodId + "-" + subjectId + ".xlsx")
                        .build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(imports.template(classId, assessmentPeriodId, subjectId));
    }

    /**
     * 성적 엑셀 가져오기 시작 (작업).
     * Starts an Excel score import (job; progress at {@code /jobs/{id}}, error report on {@code IMPORT_ROW_ERRORS}).
     *
     * @param classId class
     * @param body    request
     * @return 202 with the job
     */
    // req: API-SCO-05, FR-SCO-003
    @PostMapping("/classes/{classId}/scores/import")
    public ResponseEntity<Queued> importScores(@PathVariable long classId, @Valid @RequestBody ImportRequest body) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(imports.start(classId, body.assessmentPeriodId(), body.subjectId(), body.fileId()));
    }
}
