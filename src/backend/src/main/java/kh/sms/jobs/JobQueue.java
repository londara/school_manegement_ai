package kh.sms.jobs;

import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.i18n.MessageResolver;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.context.NoSuchMessageException;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 작업 큐 서비스: 작업 넣기와 상태 조회.
 * Job queue: queue a job for the logged-in user, and read a job's status (API-JOB-01).
 */
// req: FR-OPS-002, API §7, API-JOB-01, ADR-007
@Service
public class JobQueue {

    /**
     * 작업 실패 내용 (사용자 언어로).
     * Why a job failed, in the reader's language.
     *
     * @param code    catalog code
     * @param message localized message
     */
    public record JobError(String code, String message) {
    }

    /**
     * 작업 상태 (API-JOB-01).
     * Job status as returned by API-JOB-01.
     *
     * @param id              job ID
     * @param type            job type
     * @param status          QUEUED / RUNNING / SUCCEEDED / FAILED / CANCELLED
     * @param progress        0–100
     * @param progressMessage progress text
     * @param result          summary (counts)
     * @param resultFileId    file to download (e.g. the error report)
     * @param error           failure, if any
     * @param createdAt       queued at
     * @param finishedAt      finished at
     */
    public record JobView(String id, String type, String status, int progress, String progressMessage,
            Map<String, Object> result, String resultFileId, JobError error, Instant createdAt, Instant finishedAt) {
    }

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final JobRepository repository;
    private final JobProperties properties;
    private final JsonMapper json;
    private final MessageResolver messages;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param repository job table
     * @param properties settings
     * @param json       JSON mapper
     * @param messages   message catalog
     */
    public JobQueue(JobRepository repository, JobProperties properties, JsonMapper json, MessageResolver messages) {
        this.repository = repository;
        this.properties = properties;
        this.json = json;
        this.messages = messages;
    }

    /**
     * 현재 사용자의 작업을 넣는다 — 호출자가 권한·범위를 이미 확인했어야 한다.
     * Queues a job for the current user. The caller must already have checked permission and school scope;
     * the job is queued only if the caller's transaction commits.
     *
     * @param type     job type (a {@link JobHandler#type()})
     * @param schoolId school the job works on, or {@code null}
     * @param payload  input (serialized as JSON)
     * @return the job ID
     */
    // req: FR-OPS-002, API §7
    @Transactional
    public long enqueue(String type, Long schoolId, Object payload) {
        CurrentUser user = CurrentUsers.require();
        return repository.insert(type, schoolId, user.userId(), json.writeValueAsString(payload),
                properties.maxAttempts());
    }

    /**
     * 나중에 실행할 작업, 또는 로그인 사용자가 없는 작업을 넣는다.
     * Queues a job to start at {@code runAfter}, for the current user if there is one, else as a system job
     * (the webhook: the caller then runs with system scope). Joins the caller's transaction.
     *
     * @param type     job type
     * @param schoolId school or {@code null}
     * @param payload  input (serialized as JSON)
     * @param runAfter earliest start, or {@code null} for now
     * @return the job ID
     */
    // req: ADR-007 #1, ADR-010
    @Transactional
    public long enqueueAt(String type, Long schoolId, Object payload, java.time.Instant runAfter) {
        Long requestedBy = CurrentUsers.find().map(CurrentUser::userId).orElse(null);
        return repository.insert(type, schoolId, requestedBy, json.writeValueAsString(payload),
                properties.maxAttempts(), runAfter);
    }

    /**
     * 작업 상태 (본인 작업만; 남의 작업은 404).
     * Status of one of the caller's own jobs; anyone else's job answers 404 (no hint that it exists).
     *
     * @param jobId job ID
     * @return the status
     */
    // req: API-JOB-01
    @Transactional(readOnly = true)
    public JobView get(long jobId) {
        CurrentUser user = CurrentUsers.require();
        JobRepository.JobRow row = repository.find(jobId)
                .filter(j -> j.requestedBy() != null && j.requestedBy() == user.userId())
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        JobError error = null;
        if ("FAILED".equals(row.status()) && row.errorCode() != null) {
            Locale locale = LocaleContextHolder.getLocale();
            Map<String, Object> args = row.errorDetail() == null ? Map.of() : json.readValue(row.errorDetail(), MAP);
            String message;
            try {
                message = messages.resolve("error." + row.errorCode(), args, locale);
            } catch (NoSuchMessageException e) {
                message = messages.resolve(ErrorCode.JOB_FAILED.messageKey(), Map.of(), locale);
            }
            error = new JobError(row.errorCode(), message);
        }
        return new JobView(String.valueOf(row.id()), row.type(), row.status(), row.progress(), row.progressMessage(),
                row.result() == null ? null : json.readValue(row.result(), MAP),
                row.resultFileId() == null ? null : String.valueOf(row.resultFileId()), error, row.createdAt(),
                row.finishedAt());
    }
}
