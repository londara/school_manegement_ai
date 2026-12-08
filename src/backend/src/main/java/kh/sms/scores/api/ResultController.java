package kh.sms.scores.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import kh.sms.scores.application.ResultService;
import kh.sms.scores.application.ResultService.Queued;
import kh.sms.scores.application.ResultService.RankingList;
import kh.sms.scores.application.ResultService.ResultType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 성적 계산·석차 API.
 * Result calculation (background job) and the class ranking list (API §9.13).
 */
// req: FR-RES-001, FR-RES-003, API-RES-01..03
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
     */
    public record CalculateRequest(@NotNull ResultType resultType, Long assessmentPeriodId, Long semesterId,
            Long academicYearId) {
    }

    private final ResultService results;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param results result service
     */
    public ResultController(ResultService results) {
        this.results = results;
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
                body.assessmentPeriodId(), body.semesterId()));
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
                body.assessmentPeriodId(), body.semesterId(), body.academicYearId()));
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
}
