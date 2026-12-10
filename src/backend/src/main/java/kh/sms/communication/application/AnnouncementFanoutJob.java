package kh.sms.communication.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kh.sms.communication.notify.MessageKind;
import kh.sms.jobs.JobContext;
import kh.sms.jobs.JobHandler;
import kh.sms.jobs.JobQueue;
import kh.sms.jobs.JobResult;
import kh.sms.shared.db.DbTime;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 공지를 텔레그램으로 보내는 작업 (대상·대상층의 연결된 사용자 모두, 가장 낮은 우선순위).
 * Background job that queues an announcement to every user of its target and audience with Telegram linked, at
 * the lowest priority (absence alerts and results go first). A national announcement is first split into one job
 * per province (RA-6-05).
 *
 * <p>One set-based {@code insert … select} (no row-by-row loop), so a district or province announcement stays one
 * statement; the dedupe key ({@code ANN:<id>:<user>}) makes a retry harmless. A removed announcement sends nothing.
 * Recipients: <b>parents</b> = guardians with a login of students actively enrolled in the target;
 * <b>students</b> = those students' own logins; <b>staff</b> = users with a school role at a school of the target,
 * plus for a district or province target its officers; <b>all</b> = the three together.
 */
// req: FR-COM-001, FR-COM-003, BR-063, ADR-010 (priority 3)
@Service
public class AnnouncementFanoutJob implements JobHandler {

    /** Job type. */
    public static final String TYPE = "ANNOUNCEMENT_TELEGRAM";
    /** Telegram allows 4096 characters; the title, a blank line and the text must fit. */
    static final int MAX_TEXT = 4000;

    /**
     * 작업 입력.
     * Job input.
     *
     * @param announcementId announcement
     * @param provinceId     for a national announcement: the one province this job covers; {@code null} on the
     *                       first job, which only splits the work into one job per province (RA-6-05)
     */
    public record Payload(long announcementId, Long provinceId) {

        /**
         * 첫 작업 입력.
         * The input of the first job.
         *
         * @param announcementId announcement
         */
        public Payload(long announcementId) {
            this(announcementId, null);
        }
    }

    private record Target(Long schoolId, Long classId, Long districtId, Long provinceId, String audience, String text) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final JobQueue jobs;

    /**
     * 생성자.
     * Creates the job.
     *
     * @param jdbc      JDBC client
     * @param txManager transaction manager
     * @param clock     clock
     * @param jobs      job queue (a national announcement becomes one job per province)
     */
    public AnnouncementFanoutJob(JdbcClient jdbc, PlatformTransactionManager txManager, Clock clock, JobQueue jobs) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
        this.jobs = jobs;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public JobResult run(JobContext context) {
        Payload p = context.payload(Payload.class);
        if (p.provinceId() == null && isNational(p.announcementId())) {
            // RA-6-05: a national announcement reaches millions of users; one statement for all of them would hold
            // one long transaction. One job per province keeps each insert to a few hundred thousand rows, lets the
            // worker spread them, and a retry repeats one province only (the dedupe key makes it harmless).
            Integer split = tx.execute(s -> {
                List<Long> provinces = jdbc.sql("select cast(id as bigint) from provinces order by id")
                        .query(Long.class).list();
                provinces.forEach(province -> jobs.enqueueAt(TYPE, null, new Payload(p.announcementId(), province),
                        null));
                return provinces.size();
            });
            return JobResult.of(Map.of("provinceJobs", split == null ? 0 : split));
        }
        Integer queued = tx.execute(s -> fanOut(p.announcementId(), p.provinceId()));
        return JobResult.of(Map.of("queued", queued == null ? 0 : queued));
    }

    private boolean isNational(long id) {
        return jdbc.sql("""
                        select count(*) from announcements
                        where id = ? and removed_at is null and school_id is null and district_id is null
                          and province_id is null""")
                .param(id).query(Long.class).single() > 0;
    }

    /**
     * Queues the messages of one announcement; {@code part} limits a national announcement to one province.
     */
    private int fanOut(long id, Long part) {
        Target t = jdbc.sql("""
                        select school_id, class_id, cast(district_id as bigint), cast(province_id as bigint),
                               audience, title, body
                        from announcements where id = ? and removed_at is null""")
                .param(id)
                .query((rs, n) -> {
                    String text = rs.getString(6) + "\n\n" + rs.getString(7);
                    return new Target(rs.getObject(1, Long.class), rs.getObject(2, Long.class),
                            rs.getObject(3, Long.class), rs.getObject(4, Long.class), rs.getString(5),
                            text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT - 1) + "…" : text);
                })
                .optional().orElse(null);
        if (t == null) {
            return 0;
        }
        Map<String, Object> params = new LinkedHashMap<>();
        // the target's schools
        String schools;
        if (t.schoolId() != null) {
            schools = "select cast(:school as bigint)";
            params.put("school", t.schoolId());
        } else if (t.districtId() != null) {
            schools = "select id from schools where district_id = :district";
            params.put("district", t.districtId());
        } else if (t.provinceId() != null) {
            schools = "select s.id from schools s join districts d on d.id = s.district_id where d.province_id = :province";
            params.put("province", t.provinceId());
        } else if (part != null) {
            // one province of a national announcement (RA-6-05)
            schools = "select s.id from schools s join districts d on d.id = s.district_id where d.province_id = :part";
            params.put("part", part);
        } else {
            schools = "select id from schools";
        }
        String classFilter = t.classId() == null ? "" : " and e.class_id = :class";
        if (t.classId() != null) {
            params.put("class", t.classId());
        }
        StringBuilder who = new StringBuilder();
        String audience = t.audience();
        if ("ALL".equals(audience) || "PARENTS".equals(audience)) {
            who.append("""
                    select g.user_id from guardians g
                    join student_guardians sg on sg.guardian_id = g.id
                    join enrollments e on e.student_id = sg.student_id and e.status = 'ACTIVE'
                    where g.user_id is not null and e.school_id in (%s)%s""".formatted(schools, classFilter));
        }
        if ("ALL".equals(audience) || "STUDENTS".equals(audience)) {
            who.append(who.isEmpty() ? "" : " union ").append("""
                    select s.user_id from students s
                    join enrollments e on e.student_id = s.id and e.status = 'ACTIVE'
                    where s.user_id is not null and e.school_id in (%s)%s""".formatted(schools, classFilter));
        }
        if ("ALL".equals(audience) || "STAFF".equals(audience)) {
            who.append(who.isEmpty() ? "" : " union ")
                    .append("select ur.user_id from user_roles ur where ur.school_id in (%s)".formatted(schools));
            if (t.districtId() != null) {
                who.append(" union select ur.user_id from user_roles ur where ur.district_id = :district");
            } else if (t.provinceId() != null) {
                who.append(" union select ur.user_id from user_roles ur where ur.province_id = :province "
                        + "or ur.district_id in (select id from districts where province_id = :province)");
            }
        }
        Timestamp now = DbTime.timestamp(clock);
        params.put("priority", MessageKind.ANNOUNCEMENT.priority());
        params.put("message", t.text());
        params.put("id", id);
        params.put("prefix", "ANN:" + id + ":");
        params.put("now", now);
        return jdbc.sql("""
                        insert into notifications (user_id, chat_id, channel, bot, priority, kind, message, related_type,
                                                   related_id, dedupe_key, send_after, created_at)
                        select u.id, u.telegram_chat_id, 'TELEGRAM', u.telegram_bot, :priority, 'ANNOUNCEMENT', :message,
                               'announcements', :id, :prefix || cast(u.id as varchar(20)), :now, :now
                        from users u
                        where u.id in (%s) and u.is_active and u.telegram_chat_id is not null
                        on conflict do nothing""".formatted(who))
                .params(params).update();
    }
}
