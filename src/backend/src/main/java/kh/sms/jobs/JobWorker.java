package kh.sms.jobs;

import io.micrometer.core.instrument.MeterRegistry;
import java.lang.management.ManagementFactory;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import kh.sms.shared.config.AppProperties;
import kh.sms.shared.db.SystemScope;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 작업 워커: 큐를 폴링해 처리기를 실행한다.
 * Job worker: polls the queue and runs the handlers on virtual threads.
 *
 * <p>Runs only in the {@code worker} process by default ({@code app.jobs.enabled} overrides). Failures:
 * {@link JobFailure} / {@link ApiException} end the job at once; anything else is retried with exponential
 * back-off until {@code maxAttempts}. A job whose worker dies is picked up again after {@code stuckAfter}.
 * Logs carry the job ID and type only — never the payload (it may contain personal data).
 */
// req: FR-OPS-002, NFR-AVAIL-04, ADR-007 #2 / #4
@Component
public class JobWorker implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(JobWorker.class);
    private static final long RECOVER_EVERY_MS = 30_000;

    private final JobRepository repository;
    private final Map<String, JobHandler> handlers;
    private final JobProperties properties;
    private final JsonMapper json;
    private final Clock clock;
    private final boolean enabled;
    private final String workerId;
    private final MeterRegistry meters;

    /** Metric of finished attempts: {@code sms_jobs_finished_total{type, outcome}} (alerts on nightly jobs). */
    static final String FINISHED = "sms.jobs.finished";
    /** Outcomes of an attempt. */
    static final List<String> OUTCOMES = List.of("succeeded", "failed", "retry");

    private volatile boolean running;
    private Thread poller;
    private ExecutorService executor;
    private Semaphore permits;

    /**
     * 생성자.
     * Creates the worker.
     *
     * @param repository job table
     * @param handlers   all job handlers
     * @param properties settings
     * @param app        process type
     * @param json       JSON mapper
     * @param clock      clock
     * @param meters     metrics (finished attempts per type and outcome)
     */
    public JobWorker(JobRepository repository, List<JobHandler> handlers, JobProperties properties, AppProperties app,
            JsonMapper json, Clock clock, MeterRegistry meters) {
        this.repository = repository;
        this.meters = meters;
        this.handlers = handlers.stream().collect(Collectors.toMap(JobHandler::type, Function.identity()));
        this.properties = properties;
        this.json = json;
        this.clock = clock;
        this.enabled = properties.enabled() != null ? properties.enabled()
                : app.process() == AppProperties.ProcessType.WORKER;
        this.workerId = ManagementFactory.getRuntimeMXBean().getName() + "-" + UUID.randomUUID().toString().substring(0, 8);
        // every series exists from the start at 0, so Prometheus' increase() also sees each type's first run
        this.handlers.keySet().forEach(type -> OUTCOMES.forEach(outcome -> finished(type, outcome, 0)));
    }

    // req: NFR-OPS-MON (alert when a nightly job did not succeed), RUNBOOK §6
    private void finished(String type, String outcome, int n) {
        meters.counter(FINISHED, "type", type, "outcome", outcome).increment(n);
    }

    @Override
    public void start() {
        if (!enabled || running) {
            return;
        }
        running = true;
        executor = Executors.newVirtualThreadPerTaskExecutor();
        permits = new Semaphore(Math.max(1, properties.concurrency()));
        poller = Thread.ofPlatform().name("job-poller").daemon().start(this::loop);
        LOG.info("Job worker {} started (concurrency {}, handlers {})", workerId, properties.concurrency(),
                handlers.keySet());
    }

    @Override
    public void stop() {
        running = false;
        if (poller != null) {
            poller.interrupt();
        }
        if (executor != null) {
            executor.shutdown();
            try {
                // Unfinished jobs are picked up again by another worker after stuckAfter.
                executor.awaitTermination(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void loop() {
        long lastRecover = 0;
        while (running) {
            try {
                long nowMs = clock.millis();
                if (nowMs - lastRecover >= RECOVER_EVERY_MS) {
                    recoverStuck();
                    lastRecover = nowMs;
                }
                int free = permits.availablePermits();
                if (free == 0) {
                    // every slot busy: wait for one to free up, not a whole poll interval (S4-T09: the queue
                    // otherwise drained at most `concurrency` jobs per poll interval however short the jobs were)
                    if (permits.tryAcquire(properties.pollInterval().toMillis(), TimeUnit.MILLISECONDS)) {
                        permits.release();
                    }
                    continue;
                }
                List<JobRepository.ClaimedJob> claimed = repository.claim(workerId, free);
                for (JobRepository.ClaimedJob job : claimed) {
                    permits.acquire();
                    executor.submit(() -> {
                        try {
                            execute(job);
                        } finally {
                            permits.release();
                        }
                    });
                }
                if (claimed.isEmpty()) {
                    Thread.sleep(properties.pollInterval().toMillis());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                LOG.warn("Job polling failed; retrying", e);
                sleepQuietly();
            }
        }
    }

    /**
     * 멈춘 작업 복구.
     * Recovers jobs whose worker died.
     *
     * @return number of jobs recovered
     */
    // req: NFR-AVAIL-04
    public int recoverStuck() {
        int n = repository.recoverStuck(clock.instant().minus(properties.stuckAfter()));
        if (n > 0) {
            LOG.warn("Recovered {} stuck job(s)", n);
        }
        return n;
    }

    /**
     * 대기 작업을 지금 이 스레드에서 처리한다 (테스트·운영 도구용).
     * Claims and runs waiting jobs on the calling thread until none are left (tests, operator tools).
     *
     * @return number of jobs run
     */
    public int runPending() {
        int count = 0;
        List<JobRepository.ClaimedJob> claimed;
        while (!(claimed = repository.claim(workerId, 10)).isEmpty()) {
            for (JobRepository.ClaimedJob job : claimed) {
                execute(job);
                count++;
            }
        }
        return count;
    }

    void execute(JobRepository.ClaimedJob job) {
        // this attempt's own lock: an older attempt of the same job in this process cannot record its outcome
        String lock = job.lock();
        JobHandler handler = handlers.get(job.type());
        if (handler == null) {
            LOG.error("No handler for job {} of type {}", job.id(), job.type());
            repository.fail(lock, job.id(), ErrorCode.JOB_FAILED.name(), null, null, null);
            finished(job.type(), "failed", 1);
            return;
        }
        JobContext context = new JobContext(job, repository, json);
        try {
            JobResult result = SystemScope.run(() -> {
                try {
                    return handler.run(context);
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new JobExecutionException(e);
                }
            });
            repository.succeed(lock, job.id(), result == null || result.summary() == null ? null
                    : json.writeValueAsString(result.summary()), result == null ? null : result.fileId());
            finished(job.type(), "succeeded", 1);
        } catch (JobFailure f) {
            repository.fail(lock, job.id(), f.code().name(), json.writeValueAsString(f.args()),
                    f.summary() == null ? null : json.writeValueAsString(f.summary()), f.fileId());
            finished(job.type(), "failed", 1);
        } catch (ApiException e) {
            if (e.code() == ErrorCode.SERVICE_UNAVAILABLE && job.attempts() < job.maxAttempts()) {
                // "busy" (e.g. no free password-hash slot, virus scanner down) is temporary: try again later
                Instant next = clock.instant().plus(properties.retryDelay(job.attempts()));
                LOG.warn("Job {} ({}) attempt {} busy; retry at {}", job.id(), job.type(), job.attempts(), next);
                repository.retryLater(lock, job.id(), next, e.code().name());
                finished(job.type(), "retry", 1);
            } else {
                repository.fail(lock, job.id(), e.code().name(), json.writeValueAsString(e.args()), null, null);
                finished(job.type(), "failed", 1);
            }
        } catch (RuntimeException e) {
            Throwable cause = e instanceof JobExecutionException ? e.getCause() : e;
            if (job.attempts() < job.maxAttempts()) {
                Instant next = clock.instant().plus(properties.retryDelay(job.attempts()));
                LOG.warn("Job {} ({}) attempt {} failed; retry at {}", job.id(), job.type(), job.attempts(), next, cause);
                repository.retryLater(lock, job.id(), next, ErrorCode.JOB_FAILED.name());
                finished(job.type(), "retry", 1);
            } else {
                LOG.error("Job {} ({}) failed after {} attempts", job.id(), job.type(), job.attempts(), cause);
                repository.fail(lock, job.id(), ErrorCode.JOB_FAILED.name(), null, null, null);
                finished(job.type(), "failed", 1);
            }
        }
    }

    private void sleepQuietly() {
        try {
            Thread.sleep(properties.pollInterval().toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Wraps a checked exception from a handler so it can cross {@link SystemScope#run}. */
    static final class JobExecutionException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        JobExecutionException(Throwable cause) {
            super(cause);
        }
    }
}
