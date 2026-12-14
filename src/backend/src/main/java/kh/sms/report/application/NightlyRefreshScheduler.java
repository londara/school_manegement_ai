package kh.sms.report.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.Map;
import kh.sms.audit.AuditChainJob;
import kh.sms.jobs.JobQueue;
import kh.sms.retention.RetentionJob;
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.db.DatabaseKind;
import kh.sms.shared.db.SystemScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 야간 보고서 갱신 예약: 밤 01:00 (캄보디아) 이후 하루 한 번 작업을 대기열에 넣는다.
 * Queues the nightly report refresh once a day after {@code app.reports.refresh-at} (Cambodia time). Every process
 * may run this check: on PostgreSQL an advisory lock and "already queued since tonight's time" keep it to one
 * job a night across processes, and a process that starts late still queues the missed night's refresh.
 */
// req: FR-RPT-005, S7-T07 (nightly refresh, finished before 06:00)
@Component
public class NightlyRefreshScheduler implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(NightlyRefreshScheduler.class);
    private static final long LOCK_KEY = 7_070_001L;

    private final JdbcClient jdbc;
    private final JobQueue jobs;
    private final ReportProperties properties;
    private final DatabaseKind database;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private volatile boolean running;
    private Thread thread;

    /**
     * 생성자.
     * Creates the scheduler.
     *
     * @param jdbc         JDBC client
     * @param jobs         job queue
     * @param properties   report settings
     * @param database     database kind (advisory lock on PostgreSQL)
     * @param transactions transaction manager
     * @param clock        clock
     */
    public NightlyRefreshScheduler(JdbcClient jdbc, JobQueue jobs, ReportProperties properties, DatabaseKind database,
            PlatformTransactionManager transactions, Clock clock) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.properties = properties;
        this.database = database;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    @Override
    public void start() {
        if (!properties.nightlyEnabled() || running) {
            return;
        }
        running = true;
        thread = Thread.ofPlatform().name("report-nightly").daemon().start(this::loop);
    }

    @Override
    public void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void loop() {
        while (running) {
            try {
                queueIfDue();
            } catch (RuntimeException e) {
                LOG.warn("Nightly report refresh: check failed; trying again later", e);
            }
            try {
                Thread.sleep(properties.checkInterval().toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * 오늘 밤 작업이 아직 없으면 대기열에 넣는다 (보고서 갱신, 보존 작업).
     * Queues tonight's jobs — the report refresh, the retention job and the audit chain check (SEC-06) — when
     * their time has passed and none was queued since.
     *
     * @return {@code true} when a job was queued
     */
    // req: FR-RPT-005, NFR-OPS-RET (S7-T09), ADR-005 #5 (SEC-06)
    public boolean queueIfDue() {
        Instant due = lastDue(clock.instant());
        return Boolean.TRUE.equals(SystemScope.run(() -> transaction.execute(status -> {
            if (database.postgres()) {
                // one process at a time decides; the others see its jobs
                jdbc.sql("select 1 from (select pg_advisory_xact_lock(?)) l").param(LOCK_KEY)
                        .query(Integer.class).single();
            }
            boolean any = false;
            for (Map.Entry<String, Object> nightly : Map.<String, Object>of(
                    ReportRefreshJob.TYPE, new ReportRefreshJob.Payload(null),
                    RetentionJob.TYPE, new RetentionJob.Payload(),
                    AuditChainJob.TYPE, new AuditChainJob.Payload(null)).entrySet()) {
                int queued = jdbc.sql("select count(*) from jobs where job_type = ? and created_at >= ?")
                        .param(nightly.getKey()).param(Timestamp.from(due)).query(Integer.class).single();
                if (queued == 0) {
                    jobs.enqueueAt(nightly.getKey(), null, nightly.getValue(), null);
                    LOG.info("Nightly job {} queued", nightly.getKey());
                    any = true;
                }
            }
            return any;
        })));
    }

    /**
     * 마지막 갱신 예정 시각.
     * The last moment the refresh became due: today's refresh time, or yesterday's before it.
     *
     * @param now now
     * @return the due moment
     */
    // req: FR-RPT-005 (nightly at 01:00 Cambodia time)
    public Instant lastDue(Instant now) {
        LocalDate today = SchoolTime.today(Clock.fixed(now, SchoolTime.ZONE));
        ZonedDateTime at = today.atTime(properties.refreshAt()).atZone(SchoolTime.ZONE);
        return (at.toInstant().isAfter(now) ? at.minusDays(1) : at).toInstant();
    }

    @Override
    public int getPhase() {
        // after the job worker
        return Integer.MAX_VALUE - 10;
    }
}
