package kh.sms.report.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import kh.sms.report.application.ReportService;
import kh.sms.report.application.ReportService.AreaDashboard;
import kh.sms.report.application.ReportService.SchoolDashboard;
import kh.sms.report.application.ReportService.SchoolReport;
import kh.sms.shared.web.PageResponse;
import org.springframework.http.CacheControl;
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
 * 대시보드와 보고서 API.
 * Dashboards and reports (API §9.17): read from the nightly summary with {@code dataAsOf}; the school dashboard's
 * "today" figures are live.
 */
// req: API-RPT-01..05, API-RPT-07, FR-RPT-001..005, S7-T07
@Tag(name = "24 Reports", description = "School, district, province and national dashboards; enrollment and "
        + "dropout reports (API-RPT)")
@RestController
@RequestMapping("/api/v1")
public class ReportController {

    /**
     * 갱신 요청.
     * Refresh request.
     *
     * @param academicYearId year ({@code null}: current)
     */
    public record RefreshRequest(Long academicYearId) {
    }

    private final ReportService reports;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param reports reports
     */
    public ReportController(ReportService reports) {
        this.reports = reports;
    }

    /**
     * 학교 대시보드.
     * The school dashboard.
     *
     * @param schoolId school
     * @return the dashboard
     */
    // req: API-RPT-01
    @GetMapping("/schools/{schoolId}/dashboard")
    public ResponseEntity<SchoolDashboard> school(@PathVariable long schoolId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reports.school(schoolId));
    }

    /**
     * 군 대시보드.
     * The district dashboard.
     *
     * @param districtId     district
     * @param academicYearId year ({@code null}: current)
     * @return the dashboard
     */
    // req: API-RPT-02
    @GetMapping("/districts/{districtId}/dashboard")
    public ResponseEntity<AreaDashboard> district(@PathVariable long districtId,
            @RequestParam(required = false) Long academicYearId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(reports.district(districtId, academicYearId));
    }

    /**
     * 도 대시보드.
     * The province dashboard.
     *
     * @param provinceId     province
     * @param academicYearId year ({@code null}: current)
     * @return the dashboard
     */
    // req: API-RPT-03
    @GetMapping("/provinces/{provinceId}/dashboard")
    public ResponseEntity<AreaDashboard> province(@PathVariable long provinceId,
            @RequestParam(required = false) Long academicYearId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(reports.province(provinceId, academicYearId));
    }

    /**
     * 전국 대시보드.
     * The national dashboard.
     *
     * @param academicYearId year ({@code null}: current)
     * @return the dashboard
     */
    // req: API-RPT-04
    @GetMapping("/national/dashboard")
    public ResponseEntity<AreaDashboard> national(@RequestParam(required = false) Long academicYearId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reports.national(academicYearId));
    }

    /**
     * 학적 보고서.
     * The enrollment report, one page of schools.
     *
     * @param scope          SCHOOL, DISTRICT, PROVINCE or NATIONAL
     * @param id             the area (not for NATIONAL)
     * @param academicYearId year ({@code null}: current)
     * @param cursor         next page
     * @param limit          schools per page
     * @return a page
     */
    // req: API-RPT-05
    @GetMapping("/reports/enrollment")
    public ResponseEntity<PageResponse<SchoolReport>> enrollment(@RequestParam String scope,
            @RequestParam(required = false) Long id, @RequestParam(required = false) Long academicYearId,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(reports.enrollment(scope, id, academicYearId, cursor, limit));
    }

    /**
     * 중도 탈락 보고서.
     * The dropout report, one page of schools.
     *
     * @param scope          SCHOOL, DISTRICT, PROVINCE or NATIONAL
     * @param id             the area (not for NATIONAL)
     * @param academicYearId year ({@code null}: current)
     * @param cursor         next page
     * @param limit          schools per page
     * @return a page
     */
    // req: API-RPT-07
    @GetMapping("/reports/dropouts")
    public ResponseEntity<PageResponse<SchoolReport>> dropouts(@RequestParam String scope,
            @RequestParam(required = false) Long id, @RequestParam(required = false) Long academicYearId,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(reports.dropouts(scope, id, academicYearId, cursor, limit));
    }

    /**
     * 지금 갱신.
     * Queues a refresh now (SYSTEM_ADMIN, nationwide).
     *
     * @param body year
     * @return 202 with the job ID
     */
    // req: FR-RPT-005
    @PostMapping("/reports/refresh")
    public ResponseEntity<Map<String, String>> refresh(@RequestBody(required = false) RefreshRequest body) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(Map.of("jobId", reports.refreshNow(body == null ? null : body.academicYearId())));
    }
}
