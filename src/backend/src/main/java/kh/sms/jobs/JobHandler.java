package kh.sms.jobs;

/**
 * 한 가지 작업 유형의 처리기.
 * Runs one type of background job (import, export, ranking ...).
 *
 * <p>Handlers run in the worker with <b>system</b> database scope. The request that queued the job already
 * checked the user's permission and school scope, so a handler must only touch the job's own school
 * ({@link JobContext#schoolId()}). Throw {@link JobFailure} for a business failure that a retry cannot fix
 * (for example rows with errors); any other exception is retried.
 */
// req: FR-OPS-002, ADR-007
public interface JobHandler {

    /**
     * 처리하는 작업 유형.
     * The job type this handler runs (e.g. {@code STUDENT_IMPORT}).
     *
     * @return the type code
     */
    String type();

    /**
     * 작업을 실행한다.
     * Runs the job.
     *
     * @param context job data and progress reporting
     * @return the result
     * @throws Exception any failure (retried unless it is a {@link JobFailure})
     */
    JobResult run(JobContext context) throws Exception;
}
