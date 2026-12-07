package kh.sms.jobs;

import java.util.Map;

/**
 * 성공한 작업의 결과.
 * Result of a finished job.
 *
 * @param summary small JSON-ready summary shown to the user (counts, never personal data)
 * @param fileId  generated file to download, or {@code null}
 */
// req: FR-OPS-002, API-JOB-01
public record JobResult(Map<String, ?> summary, Long fileId) {

    /**
     * 요약만 있는 결과.
     * A result with a summary only.
     *
     * @param summary summary
     * @return the result
     */
    public static JobResult of(Map<String, ?> summary) {
        return new JobResult(summary, null);
    }
}
