package kh.sms.communication.application;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import kh.sms.communication.notify.MessageKind;
import kh.sms.communication.notify.NotificationRepository;
import kh.sms.communication.notify.NotificationRepository.NewMessage;
import kh.sms.jobs.JobContext;
import kh.sms.jobs.JobHandler;
import kh.sms.jobs.JobQueue;
import kh.sms.jobs.JobResult;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.i18n.MessageResolver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * "성적 공개" 알림: 공개(재공개) 뒤 학급의 보호자(와 고등학생)에게 앱 알림 + 텔레그램.
 * "Results ready" (FR-PAR-005): after a class's result is published, every guardian with a login (and every
 * upper-secondary student with one) of the class gets an in-app notification, and those with Telegram linked also
 * a Telegram message with a link to the report book. Publishing again after a recalculation says "corrected".
 *
 * <p>The publish request only queues this job (README §7 item 13). The job sends nothing if the result was
 * withdrawn or published again before it ran (that later publication sends its own). Each recipient gets one
 * message per publication and child (dedupe keys), so a retry never doubles.
 */
// req: FR-PAR-005, API-RES-04, BR-039, ADR-010, S6-T07
@Service
public class ResultsReadyJob implements JobHandler {

    /** Job type. */
    public static final String TYPE = "RESULTS_READY";
    /** First upper-secondary grade: these students see their own results (BR-051). */
    static final int UPPER_SECONDARY = 10;

    /**
     * 작업 입력.
     * Job input.
     *
     * @param publicationId result publication
     * @param publishCount  the publication's count when queued (a later publish makes this job stale)
     */
    public record Payload(long publicationId, int publishCount) {
    }

    private record Publication(long yearId, long classId, String className, String type, Long periodId,
            Long semesterId, String periodKh, String periodEn, Integer semester, int count, boolean withdrawn) {
    }

    private record Recipient(long studentId, String nameKh, String nameLatin, long userId, Long chatId, int bot,
            String language) {
    }

    private final JdbcClient jdbc;
    private final JobQueue jobs;
    private final NotificationRepository outbox;
    private final MessageResolver messages;
    private final TransactionTemplate tx;
    private final String webBaseUrl;

    /**
     * 생성자.
     * Creates the job.
     *
     * @param jdbc       JDBC client
     * @param jobs       job queue
     * @param outbox     outgoing messages
     * @param messages   message texts
     * @param txManager  transaction manager
     * @param webBaseUrl web app address for the report book link
     */
    public ResultsReadyJob(JdbcClient jdbc, JobQueue jobs, NotificationRepository outbox, MessageResolver messages,
            PlatformTransactionManager txManager, @Value("${app.web-base-url:http://localhost:3000}") String webBaseUrl) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.outbox = outbox;
        this.messages = messages;
        this.tx = new TransactionTemplate(txManager);
        this.webBaseUrl = webBaseUrl.endsWith("/") ? webBaseUrl.substring(0, webBaseUrl.length() - 1) : webBaseUrl;
    }

    /**
     * 공개 트랜잭션 안에서 알림 작업을 큐에 넣는다.
     * Queues the job inside the publish transaction.
     *
     * @param schoolId      school
     * @param publicationId publication
     * @param publishCount  its count after this publish
     */
    // req: FR-PAR-005, API-RES-04
    @Transactional(propagation = Propagation.MANDATORY)
    public void schedule(long schoolId, long publicationId, int publishCount) {
        jobs.enqueue(TYPE, schoolId, new Payload(publicationId, publishCount));
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public JobResult run(JobContext context) {
        Payload p = context.payload(Payload.class);
        int[] counts = tx.execute(s -> send(p));
        return JobResult.of(Map.of("inApp", counts == null ? 0 : counts[0], "telegram", counts == null ? 0 : counts[1]));
    }

    private int[] send(Payload p) {
        Publication pub = jdbc.sql("""
                        select p.academic_year_id, p.class_id, c.name, p.result_type,
                               cast(p.assessment_period_id as bigint), cast(p.semester_id as bigint), ap.name_kh,
                               ap.name_en, sm.number, p.publish_count,
                               p.withdrawn_at is not null
                        from result_publications p
                        join classes c on c.id = p.class_id
                        left join assessment_periods ap on ap.id = p.assessment_period_id
                        left join semesters sm on sm.id = p.semester_id
                        where p.id = ?""")
                .param(p.publicationId())
                .query((rs, n) -> new Publication(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        (Long) rs.getObject(5, Long.class), (Long) rs.getObject(6, Long.class), rs.getString(7),
                        rs.getString(8), (Integer) rs.getObject(9, Integer.class), rs.getInt(10), rs.getBoolean(11)))
                .optional().orElse(null);
        if (pub == null || pub.withdrawn() || pub.count() != p.publishCount()) {
            return new int[] {0, 0};
        }
        // guardians of the class's students with a published result, and upper-secondary students themselves
        List<Recipient> recipients = jdbc.sql("""
                        select s.id, s.name_kh, s.name_latin, u.id, u.telegram_chat_id, u.telegram_bot,
                               u.preferred_language
                        from student_results r
                        join enrollments e on e.id = r.enrollment_id
                        join students s on s.id = e.student_id
                        join student_guardians sg on sg.student_id = s.id
                        join guardians g on g.id = sg.guardian_id
                        join users u on u.id = g.user_id
                        where r.academic_year_id = :year and r.class_id = :class and r.result_type = :type
                          and r.assessment_period_id is not distinct from :period
                          and r.semester_id is not distinct from :semester
                          and r.published_at is not null and u.is_active
                        union
                        select s.id, s.name_kh, s.name_latin, u.id, u.telegram_chat_id, u.telegram_bot,
                               u.preferred_language
                        from student_results r
                        join classes c on c.id = r.class_id
                        join enrollments e on e.id = r.enrollment_id
                        join students s on s.id = e.student_id
                        join users u on u.id = s.user_id
                        where r.academic_year_id = :year and r.class_id = :class and r.result_type = :type
                          and r.assessment_period_id is not distinct from :period
                          and r.semester_id is not distinct from :semester
                          and r.published_at is not null and u.is_active and c.grade_id >= :upper""")
                .param("year", pub.yearId()).param("class", pub.classId()).param("type", pub.type())
                .param("period", pub.periodId()).param("semester", pub.semesterId()).param("upper", UPPER_SECONDARY)
                .query((rs, n) -> new Recipient(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4),
                        (Long) rs.getObject(5, Long.class), rs.getInt(6), rs.getString(7)))
                .list();
        String key = p.publicationId() + ":" + p.publishCount();
        String messageKey = p.publishCount() > 1 ? "notify.resultsCorrected" : "notify.resultsReady";
        int inApp = 0;
        int telegram = 0;
        for (Recipient r : recipients) {
            boolean english = "en".equals(r.language());
            Locale locale = english ? Locale.ENGLISH : KhmerDigits.KHMER;
            String child = english && r.nameLatin() != null ? r.nameLatin() : r.nameKh();
            String title = title(pub, english);
            String inAppText = messages.resolve(messageKey, Map.of("child", child, "title", title,
                    "className", pub.className()), locale);
            if (outbox.addInApp(r.userId(), MessageKind.RESULTS_READY, inAppText, "result_publications",
                    p.publicationId(), "RESI:" + key + ":" + r.studentId() + ":" + r.userId())) {
                inApp++;
            }
            if (r.chatId() != null) {
                String text = inAppText + "\n" + link(pub, r.studentId());
                if (outbox.queueTelegram(new NewMessage(r.userId(), r.chatId(), r.bot(), MessageKind.RESULTS_READY,
                        text, "result_publications", p.publicationId(),
                        "REST:" + key + ":" + r.studentId() + ":" + r.userId(), null))) {
                    telegram++;
                }
            }
        }
        return new int[] {inApp, telegram};
    }

    private String title(Publication pub, boolean english) {
        return switch (pub.type()) {
            case "PERIOD" -> english ? pub.periodEn() : pub.periodKh();
            case "SEMESTER" -> english ? "Semester " + pub.semester()
                    : "ឆមាសទី " + KhmerDigits.toKhmer(String.valueOf(pub.semester()));
            default -> english ? "Year result" : "លទ្ធផលប្រចាំឆ្នាំ";
        };
    }

    /** The family report book page with the result selected. */
    private String link(Publication pub, long studentId) {
        StringBuilder url = new StringBuilder(webBaseUrl).append("/family/").append(studentId)
                .append("/report-book?year=").append(pub.yearId()).append("&type=").append(pub.type());
        if (pub.periodId() != null) {
            url.append("&period=").append(pub.periodId());
        }
        if (pub.semesterId() != null) {
            url.append("&semester=").append(pub.semesterId());
        }
        return url.toString();
    }
}
