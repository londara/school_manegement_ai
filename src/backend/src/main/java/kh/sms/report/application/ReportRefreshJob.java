package kh.sms.report.application;

import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import kh.sms.jobs.JobContext;
import kh.sms.jobs.JobHandler;
import kh.sms.jobs.JobResult;
import kh.sms.people.application.StudentService;
import kh.sms.people.application.StudentService.Sensitive;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 야간 보고서 요약 갱신 (학교 하나씩, 시스템 범위).
 * The nightly refresh of {@code report_school_grade_summary}: one school at a time (one short transaction each,
 * so a mistake or a slow school never holds big locks), for the school year given or the current one. Every
 * dashboard and report reads these rows, never the live tables (fast at 10,000 schools) and shows when they were
 * refreshed ({@code dataAsOf}).
 *
 * <p>Counting rules (BR-060, BR-061): each student is counted once per school and year, by their latest
 * enrollment there. Active or completed: a student of the grade (with repeaters, ID Poor and disability). Dropped
 * out: a dropout where they left. Transferred out: not a student of the sending school (the receiving school counts
 * them), only {@code transferred_out}. ID Poor and disability are encrypted (ADR-004), so they are counted here in
 * the application; only counts are kept, nothing is logged.
 */
// req: FR-RPT-001..005, BR-060, BR-061, AMB-005, S7-T07, DB design §6
@Service
public class ReportRefreshJob implements JobHandler {

    /** Job type. */
    public static final String TYPE = "REPORT_REFRESH";

    private static final Logger LOG = LoggerFactory.getLogger(ReportRefreshJob.class);

    /** Metric of finished runs by status (alerts: FAILED is critical, PARTIAL a warning). */
    static final String RUNS = "sms.report.refresh.runs";

    private final MeterRegistry meters;

    /** Unreadable class S values a run may have and still end PARTIAL, in percent of the students counted (N-06). */
    static final int UNREADABLE_LIMIT_PERCENT = 1;

    /** One school's refresh: students counted and class S values that could not be read. */
    record Refreshed(int students, int unreadable) {
    }

    /**
     * 작업 입력.
     * Job input.
     *
     * @param academicYearId year to refresh, or {@code null} for the current one
     */
    public record Payload(Long academicYearId) {
    }

    private record School(long id, int districtId, int provinceId) {
    }

    private record Enrolled(int gradeId, long studentId, String gender, String status, boolean repeater,
            byte[] sensitive, Integer keyId) {
    }

    /** Counts of one grade. */
    private static final class Counts {
        int total;
        int female;
        int repeaters;
        int repeatersFemale;
        int dropouts;
        int dropoutsFemale;
        int idPoor;
        int idPoorFemale;
        int disability;
        int disabilityFemale;
        int transferredIn;
        int transferredOut;
        int classes;
    }

    private final JdbcClient jdbc;
    private final StudentService students;
    private final TransactionTemplate perSchool;
    private final Clock clock;

    /**
     * 생성자.
     * Creates the job.
     *
     * @param jdbc         JDBC client
     * @param students     decrypts class S fields
     * @param transactions transaction manager
     * @param clock        clock
     * @param meters       metrics ({@code sms_report_refresh_runs_total{status}})
     */
    public ReportRefreshJob(JdbcClient jdbc, StudentService students, PlatformTransactionManager transactions,
            Clock clock, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.meters = meters;
        // all three series from the start, so an alert sees the first FAILED or PARTIAL run
        List.of("SUCCEEDED", "PARTIAL", "FAILED").forEach(s -> meters.counter(RUNS, "status", s));
        this.students = students;
        this.perSchool = new TransactionTemplate(transactions);
        this.perSchool.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public JobResult run(JobContext context) {
        Payload payload = context.payload(Payload.class);
        Long yearId = payload.academicYearId() != null ? payload.academicYearId()
                : perSchool.execute(s -> jdbc.sql("select id from academic_years where is_current")
                        .query(Long.class).optional().orElse(null));
        if (yearId == null) {
            return JobResult.of(Map.of("schools", 0));
        }
        // a school closed since the last run keeps no rows: its students are counted where they went (code review
        // M-2, BR-061), and its old refresh time does not hold back every "data as of" above it
        perSchool.executeWithoutResult(s -> jdbc.sql("""
                        delete from report_school_grade_summary
                        where academic_year_id = ? and school_id in (select id from schools where not is_active)""")
                .param(yearId).update());
        List<School> schools = perSchool.execute(s -> jdbc.sql("""
                        select s.id, s.district_id, d.province_id
                        from schools s join districts d on d.id = s.district_id
                        where s.is_active
                        order by s.id""")
                .query((rs, n) -> new School(rs.getLong(1), rs.getInt(2), rs.getInt(3)))
                .list());
        long runId = perSchool.execute(s -> {
            GeneratedKeyHolder keys = new GeneratedKeyHolder();
            jdbc.sql("insert into report_refresh_runs (academic_year_id, schools_total, started_at) values (?, ?, ?)")
                    .param(yearId).param(schools.size()).param(Timestamp.from(clock.instant()))
                    .update(keys, "id");
            return keys.getKeyAs(Number.class).longValue();
        });
        int done = 0;
        Instant lastBeat = clock.instant();
        int failed = 0;
        int unreadable = 0;
        int counted = 0;
        for (School school : schools) {
            try {
                Refreshed r = perSchool.execute(s -> refresh(school, yearId));
                unreadable += r == null ? 0 : r.unreadable();
                counted += r == null ? 0 : r.students();
                done++;
            } catch (RuntimeException e) {
                failed++;
                // no personal data in the message: the school and the error type only
                LOG.warn("Report refresh failed for school {}: {}", school.id(), e.getClass().getSimpleName());
            }
            int handled = done + failed;
            // every 100 schools, and at least every 30 s so big schools never look like a dead worker (review M-1)
            boolean quiet = clock.instant().isAfter(lastBeat.plusSeconds(30));
            if (handled % 100 == 0 || handled == schools.size() || quiet) {
                lastBeat = clock.instant();
                int d = done;
                int f = failed;
                int u = unreadable;
                perSchool.executeWithoutResult(s -> jdbc.sql("""
                                update report_refresh_runs set schools_done = ?, schools_failed = ?,
                                       sensitive_unreadable = ? where id = ?""")
                        .param(d).param(f).param(u).param(runId).update());
                context.progress(schools.isEmpty() ? 100 : handled * 100 / schools.size(),
                        handled + " / " + schools.size());
            }
        }
        int d = done;
        int f = failed;
        int u = unreadable;
        String status = status(f, u, counted);
        if (u > 0) {
            // MN-08 / N-06: the affected schools kept their previous ID Poor and disability counts; a few unreadable
            // values make the run PARTIAL, many (a bad key rotation) make it FAILED. Never silently lower counts.
            LOG.error("Report refresh: class S fields of {} of {} students could not be read; run {} marked {}", u,
                    counted, runId, status);
        }
        perSchool.executeWithoutResult(s -> jdbc.sql("""
                        update report_refresh_runs set schools_done = ?, schools_failed = ?, sensitive_unreadable = ?,
                               finished_at = ?, status = ?
                        where id = ?""")
                .param(d).param(f).param(u).param(Timestamp.from(clock.instant()))
                .param(status).param(runId).update());
        meters.counter(RUNS, "status", status).increment();
        return JobResult.of(Map.of("schools", done, "failed", failed, "unreadable", unreadable, "runId", runId));
    }

    /**
     * 실행 결과 상태.
     * The status of a finished run (review N-06): FAILED when a school failed or more than
     * {@link #UNREADABLE_LIMIT_PERCENT} % of the students had unreadable class S values; PARTIAL when some (fewer)
     * were unreadable; otherwise SUCCEEDED.
     *
     * @param failedSchools schools that could not be refreshed
     * @param unreadable    students whose class S values could not be read
     * @param students      students counted
     * @return SUCCEEDED, PARTIAL or FAILED
     */
    // req: MN-08, N-06 (release reviews)
    static String status(int failedSchools, int unreadable, int students) {
        if (failedSchools > 0 || (long) unreadable * 100 > (long) students * UNREADABLE_LIMIT_PERCENT) {
            return "FAILED";
        }
        return unreadable > 0 ? "PARTIAL" : "SUCCEEDED";
    }

    /**
     * 학교 하나 갱신.
     * Recounts one school's year and replaces its rows. When some class S values cannot be read, the school keeps
     * its previous ID Poor and disability counts per grade (review N-06), so a bad value never lowers them.
     *
     * @param school school
     * @param yearId year
     * @return students counted, and those whose class S fields could not be read (MN-08)
     */
    // req: BR-060, BR-061, MN-08 (release review), N-06
    Refreshed refresh(School school, long yearId) {
        int[] unreadable = {0};
        List<Enrolled> rows = jdbc.sql("""
                        select c.grade_id, e.student_id, s.gender, e.status, e.is_repeater, s.sensitive_enc,
                               s.sensitive_key_id
                        from classes c
                        join enrollments e on e.class_id = c.id
                        join students s on s.id = e.student_id
                        where c.school_id = ? and c.academic_year_id = ?
                        order by e.id""")
                .param(school.id()).param(yearId)
                .query((rs, n) -> {
                    int key = rs.getInt(7);
                    return new Enrolled(rs.getInt(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                            rs.getBoolean(5), rs.getBytes(6), rs.wasNull() ? null : key);
                })
                .list();
        // the latest enrollment of each student at this school in the year (a class change leaves two)
        Map<Long, Enrolled> latest = new HashMap<>();
        for (Enrolled e : rows) {
            latest.put(e.studentId(), e);
        }
        Map<Integer, Counts> grades = new TreeMap<>();
        for (Enrolled e : latest.values()) {
            Counts c = grades.computeIfAbsent(e.gradeId(), g -> new Counts());
            boolean female = "F".equals(e.gender());
            switch (e.status()) {
                case "ACTIVE", "COMPLETED" -> {
                    c.total++;
                    c.female += female ? 1 : 0;
                    if (e.repeater()) {
                        c.repeaters++;
                        c.repeatersFemale += female ? 1 : 0;
                    }
                    Sensitive s = sensitive(e, unreadable);
                    if (s != null && Boolean.TRUE.equals(s.isIdPoor())) {
                        c.idPoor++;
                        c.idPoorFemale += female ? 1 : 0;
                    }
                    if (s != null && Boolean.TRUE.equals(s.hasDisability())) {
                        c.disability++;
                        c.disabilityFemale += female ? 1 : 0;
                    }
                }
                case "DROPPED_OUT" -> {
                    c.dropouts++;
                    c.dropoutsFemale += female ? 1 : 0;
                }
                case "TRANSFERRED_OUT" -> c.transferredOut++;
                default -> {
                    // no other status
                }
            }
        }
        jdbc.sql("""
                        select c.grade_id, count(distinct e.student_id)
                        from student_transfers t
                        join enrollments e on e.id = t.to_enrollment_id
                        join classes c on c.id = e.class_id
                        where t.to_school_id = ? and t.status = 'ACCEPTED' and c.academic_year_id = ?
                        group by c.grade_id""")
                .param(school.id()).param(yearId)
                .query((rs, n) -> grades.computeIfAbsent(rs.getInt(1), g -> new Counts()).transferredIn = rs.getInt(2))
                .list();
        jdbc.sql("select grade_id, count(*) from classes where school_id = ? and academic_year_id = ? group by grade_id")
                .param(school.id()).param(yearId)
                .query((rs, n) -> grades.computeIfAbsent(rs.getInt(1), g -> new Counts()).classes = rs.getInt(2))
                .list();

        if (unreadable[0] > 0) {
            keepPreviousSensitiveCounts(school.id(), yearId, grades);
        }
        jdbc.sql("delete from report_school_grade_summary where school_id = ? and academic_year_id = ?")
                .param(school.id()).param(yearId).update();
        Timestamp now = Timestamp.from(clock.instant());
        for (Map.Entry<Integer, Counts> g : grades.entrySet()) {
            Counts c = g.getValue();
            jdbc.sql("""
                            insert into report_school_grade_summary (school_id, academic_year_id, grade_id, district_id,
                                   province_id, students_total, students_female, repeaters_total, repeaters_female,
                                   dropouts_total, dropouts_female, id_poor_total, id_poor_female, disability_total,
                                   disability_female, transferred_in, transferred_out, classes, refreshed_at)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                    .param(school.id()).param(yearId).param(g.getKey()).param(school.districtId())
                    .param(school.provinceId()).param(c.total).param(c.female).param(c.repeaters)
                    .param(c.repeatersFemale).param(c.dropouts).param(c.dropoutsFemale).param(c.idPoor)
                    .param(c.idPoorFemale).param(c.disability).param(c.disabilityFemale).param(c.transferredIn)
                    .param(c.transferredOut).param(c.classes).param(now)
                    .update();
        }
        int counted = grades.values().stream().mapToInt(c -> c.total).sum();
        return new Refreshed(counted, unreadable[0]);
    }

    /** N-06: the previous run's ID Poor and disability counts replace the new (too low) ones, per grade. */
    private void keepPreviousSensitiveCounts(long schoolId, long yearId, Map<Integer, Counts> grades) {
        jdbc.sql("""
                        select grade_id, id_poor_total, id_poor_female, disability_total, disability_female
                        from report_school_grade_summary where school_id = ? and academic_year_id = ?""")
                .param(schoolId).param(yearId)
                .query(rs -> {
                    Counts c = grades.get(rs.getInt(1));
                    if (c != null) {
                        c.idPoor = rs.getInt(2);
                        c.idPoorFemale = rs.getInt(3);
                        c.disability = rs.getInt(4);
                        c.disabilityFemale = rs.getInt(5);
                    }
                });
    }

    private Sensitive sensitive(Enrolled e, int[] unreadable) {
        if (e.sensitive() == null) {
            return null;
        }
        try {
            return students.decodeSensitive(e.studentId(), e.sensitive(), e.keyId());
        } catch (RuntimeException ex) {
            // counted as "not known"; the student ID only, never the content
            LOG.warn("Report refresh: class S fields of student {} could not be read", e.studentId());
            unreadable[0]++;
            return null;
        }
    }
}
