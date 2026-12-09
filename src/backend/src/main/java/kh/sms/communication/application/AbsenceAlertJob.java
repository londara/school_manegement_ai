package kh.sms.communication.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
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
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.i18n.MessageKey;
import kh.sms.shared.i18n.MessageResolver;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결석 알림: 출결 저장 30분 뒤, 그때의 출결표로 보호자 텔레그램에 보낸다.
 * Absence alerts (FR-ATT-007, BR-027): a saved sheet queues this job to run {@code absence_alert_delay_minutes}
 * (30) later. The job reads the sheet <i>as it is then</i>, so a correction in those minutes counts: a child
 * marked present again gets no alert. Each absent child's guardians with Telegram linked get one message per
 * child and day (dedupe key), in their language; a later save that runs again sends nothing twice. Corrections
 * after the alert went out send nothing more (PM 2026-12-09). Only today's sheet alerts; an old date does not.
 *
 * <p>Saving attendance never waits for Telegram: the save only inserts this job (README §7 item 13).
 */
// req: FR-ATT-007, BR-027, ADR-010, S6-T06
@Service
public class AbsenceAlertJob implements JobHandler {

    /** Job type. */
    public static final String TYPE = "ABSENCE_ALERT";
    static final int DEFAULT_DELAY_MINUTES = 30;

    /**
     * 작업 입력: 저장된 출결 세션.
     * Job input: the saved attendance session.
     *
     * @param yearId    academic year (partition key)
     * @param sessionId attendance session
     */
    public record Payload(long yearId, long sessionId) {
    }

    private record Absent(long studentId, String nameKh, String nameLatin, String status, long userId, long chatId,
            int bot, String language) {
    }

    private final JdbcClient jdbc;
    private final JobQueue jobs;
    private final NotificationRepository outbox;
    private final MessageResolver messages;
    private final TransactionTemplate tx;
    private final Clock clock;

    /**
     * 생성자.
     * Creates the job.
     *
     * @param jdbc      JDBC client
     * @param jobs      job queue
     * @param outbox    outgoing messages
     * @param messages  message texts
     * @param txManager transaction manager
     * @param clock     clock (Cambodia dates)
     */
    public AbsenceAlertJob(JdbcClient jdbc, JobQueue jobs, NotificationRepository outbox, MessageResolver messages,
            PlatformTransactionManager txManager, Clock clock) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.outbox = outbox;
        this.messages = messages;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    /**
     * 출결 저장 트랜잭션 안에서 알림 작업을 예약한다 (오늘 출결이고 결석이 있을 때만).
     * Schedules the alert job inside the save's transaction, only for today's sheet with an absence.
     *
     * @param schoolId  school
     * @param yearId    academic year
     * @param sessionId attendance session
     * @param date      sheet date
     * @param anyAbsent whether the saved sheet has an absent student
     */
    // req: FR-ATT-007, PM 2026-12-09 (30 minutes after save)
    @Transactional(propagation = Propagation.MANDATORY)
    public void schedule(long schoolId, long yearId, long sessionId, LocalDate date, boolean anyAbsent) {
        if (!anyAbsent || !date.equals(SchoolTime.today(clock))) {
            return;
        }
        int minutes = jdbc.sql("select setting_value from system_settings "
                + "where setting_key = 'absence_alert_delay_minutes'").query(String.class).optional()
                .map(String::strip).map(Integer::parseInt).orElse(DEFAULT_DELAY_MINUTES);
        Instant runAfter = clock.instant().plus(Duration.ofMinutes(minutes));
        jobs.enqueueAt(TYPE, schoolId, new Payload(yearId, sessionId), runAfter);
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public JobResult run(JobContext context) {
        Payload p = context.payload(Payload.class);
        Integer queued = tx.execute(s -> send(p));
        return JobResult.of(Map.of("queued", queued == null ? 0 : queued));
    }

    private int send(Payload p) {
        record SessionInfo(LocalDate date, String className) {
        }
        SessionInfo session = jdbc.sql("""
                        select a.attendance_date, c.name from attendance_sessions a join classes c on c.id = a.class_id
                        where a.academic_year_id = ? and a.id = ?""")
                .params(p.yearId(), p.sessionId())
                .query((rs, n) -> new SessionInfo(rs.getDate(1).toLocalDate(), rs.getString(2))).optional()
                .orElse(null);
        // "the same day": a job that runs after midnight (an outage) no longer alerts
        if (session == null || !session.date().equals(SchoolTime.today(clock))) {
            return 0;
        }
        List<Absent> absent = jdbc.sql("""
                        select s.id, s.name_kh, s.name_latin, r.status, u.id, u.telegram_chat_id, u.telegram_bot,
                               u.preferred_language
                        from attendance_records r
                        join enrollments e on e.id = r.enrollment_id
                        join students s on s.id = e.student_id
                        join student_guardians sg on sg.student_id = s.id
                        join guardians g on g.id = sg.guardian_id
                        join users u on u.id = g.user_id
                        where r.academic_year_id = ? and r.attendance_session_id = ?
                          and r.status in ('ABSENT_PERMISSION', 'ABSENT_NO_PERMISSION')
                          and u.is_active and u.telegram_chat_id is not null
                        order by s.id, u.id""")
                .params(p.yearId(), p.sessionId())
                .query((rs, n) -> new Absent(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getLong(5), rs.getLong(6), rs.getInt(7), rs.getString(8)))
                .list();
        int queued = 0;
        for (Absent a : absent) {
            boolean english = "en".equals(a.language());
            Locale locale = english ? Locale.ENGLISH : KhmerDigits.KHMER;
            String name = english && a.nameLatin() != null ? a.nameLatin() : a.nameKh();
            String date = english ? session.date().toString() : KhmerDigits.toKhmer(session.date().toString());
            String text = messages.resolve("telegram.absence", Map.of("child", name, "date", date,
                    "className", session.className(), "status", new MessageKey("attendance.status." + a.status())),
                    locale);
            // one alert per child, guardian and day: a second save or a retry queues nothing new
            if (outbox.queueTelegram(new NewMessage(a.userId(), a.chatId(), a.bot(), MessageKind.ABSENCE_ALERT, text,
                    "attendance_sessions", p.sessionId(),
                    "ABS:" + a.studentId() + ":" + a.userId() + ":" + session.date(), null))) {
                queued++;
            }
        }
        return queued;
    }
}
