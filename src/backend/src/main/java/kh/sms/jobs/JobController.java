package kh.sms.jobs;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 작업 상태 API.
 * Job status API: the screen polls it to show progress and the download link.
 */
// req: API-JOB-01, FR-OPS-002
@Tag(name = "12 Jobs", description = "Background job status (API-JOB-01)")
@RestController
@RequestMapping("/api/v1/jobs")
public class JobController {

    private final JobQueue jobs;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param jobs job queue
     */
    public JobController(JobQueue jobs) {
        this.jobs = jobs;
    }

    /**
     * 작업 상태 (본인 작업만).
     * Status of one of the caller's jobs.
     *
     * @param jobId job ID
     * @return the status (never cached: it changes while the job runs)
     */
    // req: API-JOB-01
    @GetMapping("/{jobId}")
    public ResponseEntity<JobQueue.JobView> get(@PathVariable long jobId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(jobs.get(jobId));
    }
}
