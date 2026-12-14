package kh.sms.jobs;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import kh.sms.shared.db.DatabaseKind;
import kh.sms.shared.db.DbTime;
import kh.sms.shared.db.SystemScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 작업 큐 테이블 접근 (PostgreSQL {@code FOR UPDATE SKIP LOCKED}).
 * Access to the {@code jobs} table, which is the queue itself.
 *
 * <p>Workers claim waiting jobs with {@code FOR UPDATE SKIP LOCKED}: two workers never get the same job and
 * never wait for each other. Worker-side methods run in their own short transaction with system scope;
 * {@link #insert} joins the caller's transaction so a job is queued only if the caller's data commits
 * (transactional outbox, ADR-007).
 */
// req: FR-OPS-002, ADR-007 (amended 2026-12-03: PostgreSQL queue instead of Redis Streams)
@Component
public class JobRepository {

    /**
     * 워커가 가져간 작업.
     * A job claimed by a worker.
     *
     * @param id          job ID
     * @param type        job type
     * @param schoolId    school or {@code null}
     * @param requestedBy requester or {@code null}
     * @param payload     input JSON
     * @param attempts    attempts including this one
     * @param maxAttempts allowed attempts
     */
    public record ClaimedJob(long id, String type, Long schoolId, Long requestedBy, String payload, int attempts,
            int maxAttempts, String lock) {
    }

    /**
     * 작업 행 (조회용).
     * A job row, as stored.
     *
     * @param id              ID
     * @param type            type
     * @param status          status
     * @param schoolId        school
     * @param requestedBy     requester
     * @param progress        0–100
     * @param progressMessage progress text
     * @param attempts        attempts made
     * @param result          result JSON
     * @param resultFileId    result file
     * @param errorCode       catalog code of the failure
     * @param errorDetail     message arguments JSON
     * @param createdAt       queued at
     * @param startedAt       first start
     * @param finishedAt      end
     */
    public record JobRow(long id, String type, String status, Long schoolId, Long requestedBy, int progress,
            String progressMessage, int attempts, String result, Long resultFileId, String errorCode,
            String errorDetail, Instant createdAt, Instant startedAt, Instant finishedAt) {
    }

    private final JdbcClient jdbc;
    private final DatabaseKind db;
    private final TransactionTemplate tx;
    private final Clock clock;

    /**
     * 생성자.
     * Creates the repository.
     *
     * @param jdbc      JDBC client
     * @param db        database kind
     * @param txManager transaction manager
     * @param clock     clock (tests move time)
     */
    public JobRepository(JdbcClient jdbc, DatabaseKind db, PlatformTransactionManager txManager, Clock clock) {
        this.jdbc = jdbc;
        this.db = db;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    // Truncated to microseconds, what the database stores (DbTime: S4-T11, jobs left QUEUED in tests).
    private Timestamp now() {
        return DbTime.timestamp(clock);
    }

    /**
     * 작업을 큐에 넣는다 (호출자 트랜잭션 안).
     * Queues a job inside the caller's transaction.
     *
     * @param type        job type
     * @param schoolId    school or {@code null}
     * @param requestedBy requester or {@code null}
     * @param payload     input JSON
     * @param maxAttempts allowed attempts
     * @return the job ID
     */
    // req: FR-OPS-002, ADR-007 #1
    public long insert(String type, Long schoolId, Long requestedBy, String payload, int maxAttempts) {
        return insert(type, schoolId, requestedBy, payload, maxAttempts, null);
    }

    /**
     * 작업을 나중에 실행하도록 큐에 넣는다 (호출자 트랜잭션 안).
     * Queues a job that must not start before {@code runAfter}, inside the caller's transaction.
     *
     * @param type        job type
     * @param schoolId    school or {@code null}
     * @param requestedBy requester or {@code null} (a system job: the caller needs system scope)
     * @param payload     input JSON
     * @param maxAttempts allowed attempts
     * @param runAfter    earliest start, or {@code null} for now
     * @return the job ID
     */
    // req: FR-OPS-002, ADR-007 #1, ADR-010 (absence alert delay, webhook updates)
    public long insert(String type, Long schoolId, Long requestedBy, String payload, int maxAttempts, Instant runAfter) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        Timestamp now = now();
        jdbc.sql("""
                insert into jobs (job_type, school_id, requested_by, payload, max_attempts, run_after, created_at)
                values (?, ?, ?, ?, ?, ?, ?)""")
                .params(type, schoolId, requestedBy, payload, maxAttempts,
                        runAfter == null ? now : Timestamp.from(runAfter), now)
                .update(keys, "id");
        return keys.getKeyAs(Long.class);
    }

    /**
     * 시도별 잠금 표시.
     * The lock of one attempt, as {@link #claim} writes it to {@code locked_by}; pass it to the outcome updates.
     *
     * @param workerId the worker that claimed the job
     * @param attempt  the attempt number after the claim
     * @return the lock token
     */
    // req: ADR-007, release review CX-3-01
    public static String lockToken(String workerId, int attempt) {
        return workerId + "#" + attempt;
    }

    /**
     * 대기 중인 작업을 최대 {@code limit}개 가져간다.
     * Claims up to {@code limit} waiting jobs for this worker.
     *
     * @param workerId this worker's name
     * @param limit    most jobs to claim
     * @return the claimed jobs (may be empty)
     */
    // req: ADR-007 (SKIP LOCKED), NFR-SCALE
    public List<ClaimedJob> claim(String workerId, int limit) {
        // locked_by is varchar(100): pid@host (host ≤ 63) + "-" + 8 + "#attempt" stays well inside
        if (limit <= 0) {
            return List.of();
        }
        return inSystemTx(() -> {
            Timestamp now = now();
            List<long[]> rows = jdbc.sql("select id, attempts from jobs where status = 'QUEUED' and run_after <= ? "
                    + "order by run_after, id limit ? for update" + (db.postgres() ? " skip locked" : ""))
                    .params(now, limit).query((rs, n) -> new long[] {rs.getLong(1), rs.getInt(2)}).list();
            List<ClaimedJob> claimed = new ArrayList<>();
            for (long[] row : rows) {
                long id = row[0];
                int attempt = (int) row[1] + 1;
                // locked_by names the attempt, not only the worker: a stuck attempt that was put back and claimed
                // again by the same process can no longer record its outcome over the new one (review CX-3-01).
                // The token is made once, here, and handed to the attempt (N-08: it was built twice, in SQL and in
                // Java, and the two had to agree). Only a row still QUEUED with the attempts just read is taken
                // (safe even where SKIP LOCKED is missing, e.g. H2).
                String lock = lockToken(workerId, attempt);
                int taken = jdbc.sql("""
                        update jobs set status = 'RUNNING', attempts = ?, locked_by = ?, locked_at = ?,
                               heartbeat_at = ?, started_at = coalesce(started_at, ?)
                        where id = ? and status = 'QUEUED' and attempts = ?""")
                        .params(attempt, lock, now, now, now, id, attempt - 1).update();
                if (taken == 0) {
                    continue;
                }
                claimed.add(jdbc.sql("""
                        select id, job_type, school_id, requested_by, payload, attempts, max_attempts
                        from jobs where id = ?""").param(id)
                        .query((rs, n) -> new ClaimedJob(rs.getLong(1), rs.getString(2), nullableLong(rs.getObject(3)),
                                nullableLong(rs.getObject(4)), rs.getString(5), rs.getInt(6), rs.getInt(7), lock))
                        .single());
            }
            return claimed;
        });
    }

    /**
     * 진행률과 하트비트를 기록한다 (이 시도의 잠금일 때만).
     * Records progress and the heartbeat, only while the job is still locked by this attempt: an attempt that was
     * declared stuck cannot keep the newer attempt's job looking alive or overwrite its progress (review N-08).
     *
     * @param id      job ID
     * @param lock    this attempt's lock token ({@link ClaimedJob#lock()})
     * @param percent 0–100
     * @param message progress text
     * @return {@code true} when recorded
     */
    // req: FR-OPS-002, N-08
    public boolean progress(long id, String lock, int percent, String message) {
        return inSystemTx(() -> jdbc.sql("update jobs set progress = ?, progress_message = ?, heartbeat_at = ? "
                + "where id = ? and status = 'RUNNING' and locked_by = ?")
                .params(percent, truncate(message, 200), now(), id, lock).update()) > 0;
    }

    /**
     * 성공으로 끝낸다.
     * Marks the job SUCCEEDED.
     *
     * <p>All three outcome updates ({@code succeed}, {@code fail}, {@code retryLater}) only touch a job still
     * locked by this worker: a worker that was declared stuck cannot overwrite the newer attempt's result.
     *
     * @param workerId   worker that ran the job
     * @param id         job ID
     * @param resultJson result summary JSON
     * @param fileId     result file or {@code null}
     */
    public void succeed(String workerId, long id, String resultJson, Long fileId) {
        inSystemTx(() -> jdbc.sql("""
                update jobs set status = 'SUCCEEDED', progress = 100, result = ?, result_file_id = ?,
                       finished_at = ?, locked_by = null, error_code = null, error_detail = null
                where id = ? and locked_by = ?""").params(resultJson, fileId, now(), id, workerId).update());
    }

    /**
     * 처리기의 쓰기 트랜잭션 안에서 결과를 기록 (재시도 시 중복 쓰기 방지).
     * Records the result inside the handler's own write transaction (joins it). If the job is retried after that
     * transaction committed — for example marking it SUCCEEDED failed — the handler finds the result and does
     * not write again (no duplicate students from a retried import).
     *
     * @param id         job ID
     * @param resultJson summary JSON
     */
    // req: ADR-007 #3 (idempotent jobs), FR-STU-003
    public void recordResult(long id, String resultJson) {
        jdbc.sql("update jobs set result = ? where id = ?").params(resultJson, id).update();
    }

    /**
     * 이전 시도가 기록한 결과 (없으면 null).
     * The result recorded by an earlier attempt, or {@code null}.
     *
     * @param id job ID
     * @return result JSON or {@code null}
     */
    // req: ADR-007 #3
    public String recordedResult(long id) {
        return inSystemTx(() -> jdbc.sql("select result from jobs where id = ?").param(id).query(String.class)
                .optional().orElse(null));
    }

    /**
     * 실패로 끝낸다 (재시도 없음).
     * Marks the job FAILED (no more retries).
     *
     * @param workerId    worker that ran the job
     * @param id          job ID
     * @param errorCode   catalog code
     * @param errorDetail message arguments JSON
     * @param resultJson  summary JSON or {@code null}
     * @param fileId      file (error report) or {@code null}
     */
    public void fail(String workerId, long id, String errorCode, String errorDetail, String resultJson, Long fileId) {
        inSystemTx(() -> jdbc.sql("""
                update jobs set status = 'FAILED', error_code = ?, error_detail = ?, result = ?, result_file_id = ?,
                       finished_at = ?, locked_by = null
                where id = ? and locked_by = ?""")
                .params(errorCode, truncate(errorDetail, 500), resultJson, fileId, now(), id, workerId).update());
    }

    /**
     * 나중에 다시 실행하도록 되돌린다.
     * Puts the job back in the queue to run again at {@code runAfter}.
     *
     * @param workerId  worker that ran the job
     * @param id        job ID
     * @param runAfter  earliest next run
     * @param errorCode code of the last failure
     */
    public void retryLater(String workerId, long id, Instant runAfter, String errorCode) {
        inSystemTx(() -> jdbc.sql("""
                update jobs set status = 'QUEUED', run_after = ?, error_code = ?, locked_by = null,
                       locked_at = null, heartbeat_at = null
                where id = ? and locked_by = ?""").params(Timestamp.from(runAfter), errorCode, id, workerId).update());
    }

    /**
     * 워커가 죽어 멈춘 작업을 되살린다.
     * Recovers jobs whose worker died: RUNNING without heartbeat since {@code staleBefore} go back to the
     * queue, or become FAILED when they have no attempts left.
     *
     * @param staleBefore heartbeat limit
     * @return number of jobs recovered or failed
     */
    // req: NFR-AVAIL-04, ADR-007 #4
    public int recoverStuck(Instant staleBefore) {
        return inSystemTx(() -> {
            Timestamp limit = Timestamp.from(staleBefore);
            int failed = jdbc.sql("""
                    update jobs set status = 'FAILED', error_code = 'JOB_FAILED', finished_at = ?, locked_by = null
                    where status = 'RUNNING' and heartbeat_at < ? and attempts >= max_attempts""")
                    .params(now(), limit).update();
            int requeued = jdbc.sql("""
                    update jobs set status = 'QUEUED', run_after = ?, locked_by = null, locked_at = null,
                           heartbeat_at = null
                    where status = 'RUNNING' and heartbeat_at < ? and attempts < max_attempts""")
                    .params(now(), limit).update();
            return failed + requeued;
        });
    }

    /**
     * 작업 한 건 (호출자 범위 — RLS: 본인 작업만).
     * One job, read in the caller's scope (row-level security: own jobs only).
     *
     * @param id job ID
     * @return the row
     */
    public Optional<JobRow> find(long id) {
        return jdbc.sql("""
                select id, job_type, status, school_id, requested_by, progress, progress_message, attempts, result,
                       result_file_id, error_code, error_detail, created_at, started_at, finished_at
                from jobs where id = ?""").param(id)
                .query((rs, n) -> new JobRow(rs.getLong(1), rs.getString(2), rs.getString(3),
                        nullableLong(rs.getObject(4)), nullableLong(rs.getObject(5)), rs.getInt(6), rs.getString(7),
                        rs.getInt(8), rs.getString(9), nullableLong(rs.getObject(10)), rs.getString(11),
                        rs.getString(12), instant(rs.getTimestamp(13)), instant(rs.getTimestamp(14)),
                        instant(rs.getTimestamp(15))))
                .optional();
    }

    private <T> T inSystemTx(java.util.function.Supplier<T> work) {
        return SystemScope.run(() -> tx.execute(status -> work.get()));
    }

    private static Long nullableLong(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static String truncate(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }
}
