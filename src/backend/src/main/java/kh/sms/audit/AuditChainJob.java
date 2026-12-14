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
    /** Earlier days whose anchors are compared with the database each night (SEC-06). */
    static final int ANCHOR_DAYS = 7;

    private final AuditService audit;
    private final AuditAnchors anchors;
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
     * @param anchorMismatches chains that differ from the anchor kept outside the database, per day (SEC-06)
     */
    public record Outcome(LocalDate day, int chains, Map<Long, List<Long>> broken,
            Map<LocalDate, List<Long>> anchorMismatches) {
    }

    /**
     * 생성자.
     * Creates the job.
     *
     * @param audit  audit service (the chain recomputation)
     * @param anchors daily anchors outside the database (SEC-06)
     * @param jdbc   JDBC client
     * @param meters metrics
     * @param clock  clock
     */
    public AuditChainJob(AuditService audit, AuditAnchors anchors, JdbcClient jdbc, MeterRegistry meters,
            Clock clock) {
        this.audit = audit;
        this.anchors = anchors;
        // at 0 from the start: an alert on increase() must also see the first broken chain
        meters.counter("sms.audit.chain.broken");
        meters.counter("sms.audit.anchor.mismatch");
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
        summary.put("anchorMismatches", outcome.anchorMismatches().values().stream().mapToInt(List::size).sum());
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
        Map<LocalDate, List<Long>> mismatches = checkAnchors(day);
        if (broken.isEmpty() && mismatches.isEmpty()) {
            LOG.info("Audit chain intact: day {}, {} chains", day, keys.size());
        }
        return new Outcome(day, keys.size(), broken, mismatches);
    }

    /**
     * 앵커 확인: 그날의 앵커를 쓰고, 이전 날들의 앵커를 데이터베이스와 비교한다.
     * Writes the day's anchor outside the database (or, when one exists, compares with it) and compares the anchors
     * of the {@link #ANCHOR_DAYS} days before with what the database holds now. A whole day of one school deleted, or
     * a chain recomputed after an edit, no longer passes unseen (SEC-06).
     *
     * @param day the day just checked
     * @return day → chain keys that differ from their anchor
     */
    // req: SEC-06 (anchor outside the database), ADR-005 #5
    Map<LocalDate, List<Long>> checkAnchors(LocalDate day) {
        Map<LocalDate, List<Long>> mismatches = new LinkedHashMap<>();
        Map<Long, AuditAnchors.Link> today = anchors.current(day);
        if (!anchors.write(day, today)) {
            compare(day, anchors.stored(day).orElseThrow(), today, mismatches);
        }
        for (int back = 1; back <= ANCHOR_DAYS; back++) {
            LocalDate earlier = day.minusDays(back);
            anchors.stored(earlier).ifPresent(anchor -> compare(earlier, anchor, anchors.current(earlier), mismatches));
        }
        return mismatches;
    }

    private void compare(LocalDate day, Map<Long, AuditAnchors.Link> anchor, Map<Long, AuditAnchors.Link> now,
            Map<LocalDate, List<Long>> mismatches) {
        List<Long> differ = AuditAnchors.differences(anchor, now);
        if (!differ.isEmpty()) {
            mismatches.put(day, differ);
            // chain keys (school IDs) only: never the audited values
            LOG.error("Audit anchor mismatch: day {}, chains {}", day,
                    new ArrayList<>(differ.subList(0, Math.min(IDS_SHOWN, differ.size()))));
            meters.counter("sms.audit.anchor.mismatch").increment(differ.size());
        }
    }
}
