package kh.sms.audit;

import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kh.sms.jobs.JobContext;
import kh.sms.jobs.JobHandler;
import kh.sms.jobs.JobResult;
import kh.sms.shared.config.SchoolTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 감사 로그 해시 체인 야간 검증 (SEC-06).
 * The nightly audit chain check: recomputes yesterday's hash chain of every school (and the system-wide chain)
 * with {@link AuditService#verifyDay}. A broken link is logged as an error with the record IDs only and counted in
 * the metric {@code sms.audit.chain.broken}, which the operators alert on (prod-gate checklist item 9).
 */
// req: ADR-005 #5, TM-013, SEC-06 (release audit)
@Component
public class AuditChainJob implements JobHandler {

    /** Job type. */
    public static final String TYPE = "AUDIT_CHAIN_CHECK";

    private static final Logger LOG = LoggerFactory.getLogger(AuditChainJob.class);
    private static final int IDS_SHOWN = 20;

    private final AuditService audit;
    private final JdbcClient jdbc;
    private final MeterRegistry meters;
    private final Clock clock;

    /**
     * 작업 데이터.
     * The job's data.
     *
     * @param day the day to check (ISO date), or {@code null} for yesterday in Cambodia
     */
    public record Payload(String day) {
    }

    /**
     * 하루 검증 결과.
     * One day's check.
     *
     * @param day    the day
     * @param chains chains checked (schools with records that day, and the system-wide one)
     * @param broken broken record IDs per chain (school ID, or 0 for the system-wide chain); empty when intact
     */
    public record Outcome(LocalDate day, int chains, Map<Long, List<Long>> broken) {
    }

    /**
     * 생성자.
     * Creates the job.
     *
     * @param audit  audit service (the chain recomputation)
     * @param jdbc   JDBC client
     * @param meters metrics
     * @param clock  clock
     */
    public AuditChainJob(AuditService audit, JdbcClient jdbc, MeterRegistry meters, Clock clock) {
        this.audit = audit;
        this.jdbc = jdbc;
        this.meters = meters;
        this.clock = clock;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public JobResult run(JobContext context) {
        Payload p = context.payload(Payload.class);
        LocalDate day = p == null || p.day() == null
                ? SchoolTime.today(clock).minusDays(1) : LocalDate.parse(p.day());
        Outcome outcome = check(day);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("day", day.toString());
        summary.put("chains", outcome.chains());
        summary.put("broken", outcome.broken().size());
        return JobResult.of(summary);
    }

    /**
     * 하루치 모든 체인 검증.
     * Checks every chain of one day: each school with records that day and the system-wide chain.
     *
     * @param day the day (Cambodian time)
     * @return the outcome
     */
    // req: ADR-005 #5, SEC-06
    public Outcome check(LocalDate day) {
        Timestamp from = Timestamp.from(day.atStartOfDay(AuditService.CHAIN_ZONE).toInstant());
        Timestamp to = Timestamp.from(day.plusDays(1).atStartOfDay(AuditService.CHAIN_ZONE).toInstant());
        // the chain index (V72) is on (coalesce(school_id, 0), created_at)
        List<Long> keys = jdbc.sql("""
                        select distinct coalesce(school_id, 0) from audit_logs
                        where created_at >= ? and created_at < ? order by 1""")
                .param(from).param(to).query(Long.class).list();
        Map<Long, List<Long>> broken = new LinkedHashMap<>();
        for (long key : keys) {
            List<Long> ids = audit.verifyDay(day, key == 0 ? null : key);
            if (!ids.isEmpty()) {
                broken.put(key, ids);
                // record IDs only: never the audited values
                LOG.error("Audit chain broken: day {}, chain {}, {} records, first IDs {}", day, key, ids.size(),
                        new ArrayList<>(ids.subList(0, Math.min(IDS_SHOWN, ids.size()))));
                meters.counter("sms.audit.chain.broken").increment(ids.size());
            }
        }
        meters.counter("sms.audit.chain.checked").increment(keys.size());
        if (broken.isEmpty()) {
            LOG.info("Audit chain intact: day {}, {} chains", day, keys.size());
        }
        return new Outcome(day, keys.size(), broken);
    }
}
