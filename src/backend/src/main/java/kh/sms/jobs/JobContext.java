package kh.sms.jobs;

import tools.jackson.databind.json.JsonMapper;

/**
 * 실행 중인 작업의 정보와 진행률 보고.
 * Data of a running job, and progress reporting (also the heartbeat that shows the worker is alive).
 */
// req: FR-OPS-002 (users see progress), ADR-007
public final class JobContext {

    private final long id;
    private final String type;
    private final Long schoolId;
    private final Long requestedBy;
    private final String payload;
    private final int attempt;
    private final int maxAttempts;
    private final String lock;
    private final JobRepository repository;
    private final JsonMapper json;

    JobContext(JobRepository.ClaimedJob job, JobRepository repository, JsonMapper json) {
        this.id = job.id();
        this.type = job.type();
        this.schoolId = job.schoolId();
        this.requestedBy = job.requestedBy();
        this.payload = job.payload();
        this.attempt = job.attempts();
        this.maxAttempts = job.maxAttempts();
        this.lock = job.lock();
        this.repository = repository;
        this.json = json;
    }

    /**
     * 작업 ID.
     * The job ID.
     *
     * @return job ID
     */
    public long id() {
        return id;
    }

    /**
     * 작업 종류.
     * The job type.
     *
     * @return job type
     */
    public String type() {
        return type;
    }

    /**
     * 작업 대상 학교 (전국 작업은 {@code null}).
     * The school the job works on.
     *
     * @return the school the job works on, or {@code null} for nationwide jobs
     */
    public Long schoolId() {
        return schoolId;
    }

    /**
     * 작업을 요청한 사용자 (시스템 작업은 {@code null}).
     * The user who asked for the job.
     *
     * @return the user who asked for the job, or {@code null} for system jobs
     */
    public Long requestedBy() {
        return requestedBy;
    }

    /**
     * 이번 시도 번호 (1 = 첫 시도).
     * This attempt's number.
     *
     * @return this attempt's number (1 = first)
     */
    public int attempt() {
        return attempt;
    }

    /**
     * 마지막 시도인지 (실패하면 재시도 없음).
     * Whether this is the last attempt: if it fails, the job is FAILED and not retried.
     *
     * @return {@code true} on the last attempt
     */
    // req: MN-01 (release review)
    public boolean isLastAttempt() {
        return attempt >= maxAttempts;
    }

    /**
     * 작업 입력값을 읽는다.
     * Reads the job input.
     *
     * @param type payload class
     * @param <T>  payload type
     * @return the payload
     */
    public <T> T payload(Class<T> type) {
        return json.readValue(payload, type);
    }

    /**
     * 진행률을 기록한다 (하트비트 포함).
     * Records progress; also refreshes the heartbeat.
     *
     * @param percent 0–100
     * @param message short text for the user (no personal data), may be {@code null}
     */
    // req: FR-OPS-002
    public void progress(int percent, String message) {
        repository.progress(id, lock, Math.max(0, Math.min(100, percent)), message);
    }

    /**
     * 쓰기 트랜잭션 안에서 결과를 기록 (호출자 트랜잭션에 합류).
     * Records the result inside the handler's write transaction (call it from inside that transaction). Together
     * with {@link #recordedResult()} it makes a job that writes data safe to retry.
     *
     * @param summary result summary
     */
    // req: ADR-007 #3 (idempotent jobs)
    public void recordResult(java.util.Map<String, ?> summary) {
        repository.recordResult(id, json.writeValueAsString(summary));
    }

    /**
     * 이전 시도가 이미 데이터를 썼다면 그 결과 (아니면 null).
     * The summary recorded by an earlier attempt whose write committed, or {@code null}.
     *
     * @return the recorded summary or {@code null}
     */
    // req: ADR-007 #3
    @SuppressWarnings("unchecked")
    public java.util.Map<String, Object> recordedResult() {
        String recorded = repository.recordedResult(id);
        return recorded == null ? null : json.readValue(recorded, java.util.Map.class);
    }
}
