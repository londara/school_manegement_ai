package kh.sms.retention;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.jobs.FileStore;
import kh.sms.jobs.JobContext;
import kh.sms.jobs.JobHandler;
import kh.sms.jobs.JobResult;
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.db.DatabaseKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 야간 보존 작업: 보존 기간이 지난 데이터를 작은 묶음으로 지우고, 지운 건수만 감사 로그에 남긴다.
 * The nightly retention job (NFR-OPS-RET). Each rule removes exactly what is past its period, in small batches
 * (never a long lock on a big table), and each run is recorded in the audit log as counts — never names.
 *
 * <ul>
 *   <li>Notifications: 1 year (PM 2026-12-10).</li>
 *   <li>Login history: 1 year (append-only: on PostgreSQL through {@code app_purge_login_history}, V81; the
 *       function never removes anything younger than a year, V82).</li>
 *   <li>Sessions and one-time codes: 30 days after they expired (or a session was ended).</li>
 *   <li>Import uploads, import reports, exports, report book PDFs: 30 days (or their own earlier expiry); the
 *       stored content goes with the row; a scanned certificate is never removed here.</li>
 *   <li>Guardians: phone (and the login's phone and Telegram link) 1 year after the last linked student left
 *       — no student is active and the last one left over a year ago. The guardian and student records stay.</li>
 * </ul>
 */
// req: NFR-OPS-RET, FR-OPS-001, BR-056, S7-T09, ADR-010 #13
@Service
public class RetentionJob implements JobHandler {

    /** Job type. */
    public static final String TYPE = "RETENTION";

    private static final Logger LOG = LoggerFactory.getLogger(RetentionJob.class);
    /** Seen Telegram update IDs kept (CX-3-04): Telegram resends for at most 24 h. */
    static final Duration TELEGRAM_SEEN = Duration.ofDays(2);

    /**
     * 작업 입력 (없음).
     * Job input (none).
     */
    public record Payload() {
    }

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final FileStore store;
    private final DatabaseKind database;
    private final RetentionProperties properties;
    private final TransactionTemplate tx;
    private final Clock clock;

    /**
     * 생성자.
     * Creates the job.
     *
     * @param jdbc         JDBC client
     * @param audit        audit log (counts)
     * @param store        file contents
     * @param database     database kind
     * @param properties   periods
     * @param transactions transaction manager
     * @param clock        clock
     */
    public RetentionJob(JdbcClient jdbc, AuditService audit, FileStore store, DatabaseKind database,
            RetentionProperties properties, PlatformTransactionManager transactions, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.store = store;
        this.database = database;
        this.properties = properties;
        this.tx = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    @Override
    public String type() {
        return TYPE;
    }

    /** The job this thread is running and when it last showed it is alive (code review M-1). */
    private final ThreadLocal<JobContext> running = new ThreadLocal<>();
    private final ThreadLocal<Instant> lastBeat = new ThreadLocal<>();

    /**
     * 생존 신호.
     * Refreshes the job's heartbeat at most every 30 seconds while a long rule runs, so the worker does not take
     * a slow night for a dead one and start the job a second time ({@code stuckAfter}).
     *
     * @param rule the rule running now
     */
    // req: NFR-OPS-RET, ADR-007 (stuck jobs), code review M-1
    void beat(String rule) {
        JobContext context = running.get();
        Instant now = clock.instant();
        if (context != null && (lastBeat.get() == null || lastBeat.get().plusSeconds(30).isBefore(now))) {
            lastBeat.set(now);
            context.progress(0, rule);
        }
    }

    @Override
    public JobResult run(JobContext context) {
        running.set(context);
        lastBeat.remove();
        try {
            return runRules(context);
        } finally {
            running.remove();
            lastBeat.remove();
        }
    }

    private JobResult runRules(JobContext context) {
        Instant now = clock.instant();
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("notifications", record("notifications", deleteInBatches("notifications", "created_at < ?",
                before(now, properties.notifications()))));
        counts.put("loginHistory", record("login_history", loginHistory(before(now, properties.loginHistory()))));
        Timestamp sessions = before(now, properties.sessions());
        counts.put("sessions", record("user_sessions", deleteInBatches("user_sessions",
                "expires_at < ? or revoked_at < ?", sessions, sessions)));
        counts.put("codes", record("verification_codes", deleteInBatches("verification_codes", "expires_at < ?",
                before(now, properties.codes()))));
        counts.put("files", record("files", files(now)));
        counts.put("guardianContacts", record("guardians", guardianContacts(now)));
        // CX-3-04: Telegram stops resending after 24 h, so two days of seen update IDs are enough
        counts.put("telegramUpdates", record("telegram_seen_updates", deleteInBatches("telegram_seen_updates",
                "seen_at < ?", before(now, TELEGRAM_SEEN))));
        if (database.postgres()) {
            tx.executeWithoutResult(s -> jdbc.sql("select 1 from (select app_ensure_partitions()) p")
                    .query(Integer.class).single());
        }
        context.progress(100, "done");
        return JobResult.of(counts);
    }

    /**
     * 묶음 삭제.
     * Deletes matching rows {@code batchSize} at a time, each batch in its own short transaction.
     *
     * @return rows deleted
     */
    int deleteInBatches(String table, String where, Object... params) {
        int batch = properties.batchSize();
        int total = 0;
        while (true) {
            beat(table);
            Integer n = tx.execute(s -> {
                var spec = jdbc.sql("delete from " + table + " where id in (select id from " + table + " where "
                        + where + " limit " + batch + ")");
                for (Object p : params) {
                    spec = spec.param(p);
                }
                return spec.update();
            });
            total += n;
            if (n < batch) {
                return total;
            }
        }
    }

    private int loginHistory(Timestamp cutoff) {
        if (database.postgres()) {
            // append-only for the application role: the owner's narrow function drops old months (V81)
            return tx.execute(s -> jdbc.sql("select app_purge_login_history(?)").param(cutoff).query(Long.class)
                    .single()).intValue();
        }
        return tx.execute(s -> jdbc.sql("delete from login_history where created_at < ?").param(cutoff).update());
    }

    private record StoredFile(long id, String key) {
    }

    /** Files past their period; the stored content is removed after the rows are gone. */
    private int files(Instant now) {
        Timestamp cutoff = before(now, properties.files());
        Timestamp nowTs = Timestamp.from(now);
        int total = 0;
        while (true) {
            beat("files");
            List<StoredFile> batch = tx.execute(s -> {
                List<StoredFile> rows = jdbc.sql("""
                                select f.id, f.storage_key from files f
                                where (f.expires_at < ? or (f.purpose in ('IMPORT_UPLOAD', 'IMPORT_REPORT', 'EXPORT',
                                       'REPORT_BOOK') and f.created_at < ?))
                                  and not exists (select 1 from student_certificates c where c.file_id = f.id)
                                order by f.id
                                limit ?""")
                        .param(nowTs).param(cutoff).param(properties.batchSize())
                        .query((rs, n) -> new StoredFile(rs.getLong(1), rs.getString(2))).list();
                for (StoredFile f : rows) {
                    jdbc.sql("update jobs set result_file_id = null where result_file_id = ?").param(f.id()).update();
                    // a report book PDF is made again on the next request
                    jdbc.sql("delete from report_book_files where file_id = ?").param(f.id()).update();
                    jdbc.sql("delete from files where id = ?").param(f.id()).update();
                }
                return rows;
            });
            for (StoredFile f : batch) {
                try {
                    store.delete(f.key());
                } catch (RuntimeException e) {
                    // the row is gone; an orphan object is harmless and logged (no file name, the key only)
                    LOG.warn("Retention: stored content {} could not be removed: {}", f.key(),
                            e.getClass().getSimpleName());
                }
            }
            total += batch.size();
            if (batch.size() < properties.batchSize()) {
                return total;
            }
        }
    }

    /**
     * 보호자 연락처: 마지막 학생이 떠난 지 1년.
     * Clears a guardian's phone (and their login's phone and Telegram link) once no linked student is active and
     * the last one left more than the period ago. Walks the guardians once in ID order.
     */
    private int guardianContacts(Instant now) {
        Date cutoff = Date.valueOf(SchoolTime.today(Clock.fixed(now, SchoolTime.ZONE))
                .minusDays(properties.guardianContact().toDays()));
        long after = 0;
        int total = 0;
        while (true) {
            beat("guardians");
            long from = after;
            List<Long> page = tx.execute(s -> jdbc.sql("""
                            select g.id from guardians g
                            where g.id > ? and (g.phone is not null or g.user_id is not null)
                            order by g.id
                            limit ?""")
                    .param(from).param(properties.batchSize()).query(Long.class).list());
            if (page.isEmpty()) {
                return total;
            }
            after = page.get(page.size() - 1);
            List<Long> ids = new ArrayList<>(page);
            total += tx.execute(s -> {
                int cleared = 0;
                for (long id : ids) {
                    boolean left = jdbc.sql("""
                                    select case when exists (
                                               select 1 from student_guardians sg
                                               join enrollments e on e.student_id = sg.student_id
                                               where sg.guardian_id = ?)
                                           and not exists (
                                               select 1 from student_guardians sg
                                               join enrollments e on e.student_id = sg.student_id
                                               join classes c on c.id = e.class_id
                                               join academic_years ay on ay.id = c.academic_year_id
                                               where sg.guardian_id = ?
                                                 and (e.status = 'ACTIVE' or coalesce(e.left_on, ay.end_date) >= ?))
                                           -- S7-SEC-04: a linked student not in a class yet, or waiting for a
                                           -- transfer, is still a current student
                                           and not exists (
                                               select 1 from student_guardians sg
                                               where sg.guardian_id = ?
                                                 and (not exists (select 1 from enrollments e
                                                                  where e.student_id = sg.student_id)
                                                      or exists (select 1 from student_transfers t
                                                                 where t.student_id = sg.student_id
                                                                   and t.status = 'REQUESTED')))
                                           then 1 else 0 end
                                    from guardians where id = ?""")
                            .param(id).param(id).param(cutoff).param(id).param(id).query(Integer.class).single() == 1;
                    if (!left) {
                        continue;
                    }
                    int changed = jdbc.sql("""
                                    update guardians set phone = null, version = version + 1, updated_at = ?
                                    where id = ? and phone is not null""")
                            .param(Timestamp.from(now)).param(id).update();
                    changed += jdbc.sql("""
                                    update users set phone = null, telegram_chat_id = null
                                    where id = (select user_id from guardians where id = ?)
                                      and (phone is not null or telegram_chat_id is not null)""")
                            .param(id).update();
                    cleared += changed > 0 ? 1 : 0;
                }
                return cleared;
            });
        }
    }

    /** Records one rule's run as a count in the audit log (no names, no IDs). */
    private int record(String table, int count) {
        tx.executeWithoutResult(s -> audit.record(new AuditEntry("RETENTION", table, null, null, null,
                Map.of("removed", count), "nightly retention")));
        return count;
    }

    private static Timestamp before(Instant now, Duration period) {
        return Timestamp.from(now.minus(period));
    }
}
