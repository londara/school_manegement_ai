package kh.sms.communication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import kh.sms.communication.telegram.TelegramClient;
import kh.sms.communication.telegram.TelegramSender;
import kh.sms.jobs.JobWorker;
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.redis.InMemoryFastStore;
import kh.sms.support.RecordingTelegramClient;
import kh.sms.support.RecordingTelegramClient.SentMessage;
import kh.sms.support.TestAccounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 결석 알림: 저장 30분 뒤, 그때의 출결표 기준, 아동·보호자·날짜당 한 번.
 * Absence alerts: queued 30 minutes after the save, sent from the sheet as it is then (a correction counts),
 * once per child, guardian and day, only to guardians with Telegram, only for today; saving never depends on
 * Telegram.
 */
// req: S6-T06, FR-ATT-007, BR-027, PM 2026-12-09
@SpringBootTest(properties = "app.telegram.per-chat-interval=1ms")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AbsenceAlertIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private InMemoryFastStore store;
    @Autowired
    private CacheManager caches;
    @Autowired
    private JobWorker worker;
    @Autowired
    private TelegramSender sender;
    @Autowired
    private RecordingTelegramClient telegram;

    private long school;
    private long classId;
    private List<Long> enrollments;
    private Cookie director;
    private LocalDate today;
    private long chatEn;
    private long chatKm;

    @BeforeEach
    void setUp() throws Exception {
        today = SchoolTime.today(Clock.systemUTC());
        assumeTrue(today.getDayOfWeek() != DayOfWeek.SUNDAY, "no school on Sunday");
        store.clear();
        caches.getCache("school-calendar").clear();
        telegram.reset();
        jdbc.sql("delete from jobs").update();
        // other tests leave messages in the shared outbox: they would use up the per-bot rate here
        jdbc.sql("update notifications set status = 'CANCELLED' where status = 'PENDING'").update();
        TestAccounts data = new TestAccounts(jdbc, passwords);
        school = data.school(data.district());
        String year = TestAccounts.unique("Y").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .params(year, today.minusDays(200), today.plusDays(100)).update();
        long yearId = jdbc.sql("select id from academic_years where name = ?").param(year).query(Long.class).single();
        jdbc.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 7, '7A')")
                .params(school, yearId).update();
        classId = jdbc.sql("select id from classes where school_id = ?").param(school).query(Long.class).single();
        enrollments = List.of(enroll("ដារា", "Dara"), enroll("សុខា", "Sokha"), enroll("វណ្ណា", null));
        String d = TestAccounts.unique("abs.dir");
        data.user(d, false, "SCHOOL_DIRECTOR", "SCHOOL", school);
        director = TestAccounts.cookies(mvc, d)[0];

        long base = 600_000_000_000L + (System.nanoTime() % 1_000_000_000L) * 10;
        chatEn = base + 1;
        chatKm = base + 2;
        guardian(data, 0, chatEn, "en");     // Dara's mother: Telegram, English
        guardian(data, 0, null, "km");       // Dara's father: no Telegram
        guardian(data, 1, chatKm, "km");     // Sokha's mother: Telegram, Khmer
    }

    private long enroll(String nameKh, String nameLatin) {
        String code = TestAccounts.unique("TMP-AB");
        jdbc.sql("insert into students (student_code, school_id, name_kh, name_latin, gender, date_of_birth) "
                + "values (?, ?, ?, ?, 'F', date '2014-01-01')").params(code, school, nameKh, nameLatin).update();
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) select id, ?, ?, ? "
                + "from students where student_code = ?").params(classId, school, today.minusDays(200), code).update();
        return jdbc.sql("select e.id from enrollments e join students s on s.id = e.student_id "
                + "where s.student_code = ?").param(code).query(Long.class).single();
    }

    private void guardian(TestAccounts data, int child, Long chat, String language) {
        String name = TestAccounts.unique("abs.parent");
        long user = data.user(name, false, "PARENT", "SELF", null);
        jdbc.sql("update users set telegram_chat_id = ?, preferred_language = ? where id = ?")
                .params(chat, language, user).update();
        jdbc.sql("insert into guardians (name_kh, registered_school_id, user_id) values (?, ?, ?)")
                .params(name, school, user).update();
        jdbc.sql("insert into student_guardians (student_id, guardian_id, relationship) "
                + "select e.student_id, g.id, 'MOTHER' from enrollments e, guardians g where e.id = ? and g.user_id = ?")
                .params(enrollments.get(child), user).update();
    }

    private ResultActions save(LocalDate date, Integer version, String... statusPerStudent) throws Exception {
        StringBuilder sb = new StringBuilder("{");
        if (version != null) {
            sb.append("\"version\":").append(version).append(',');
        }
        sb.append("\"absences\":[");
        boolean first = true;
        for (int i = 0; i < statusPerStudent.length; i++) {
            if (statusPerStudent[i] != null) {
                sb.append(first ? "" : ",").append("{\"enrollmentId\":").append(enrollments.get(i))
                        .append(",\"status\":\"").append(statusPerStudent[i]).append("\"}");
                first = false;
            }
        }
        sb.append("]}");
        return mvc.perform(put("/api/v1/classes/" + classId + "/attendance").param("date", date.toString())
                .with(csrf()).cookie(director).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .contentType(MediaType.APPLICATION_JSON).content(sb.toString()));
    }

    /** Runs what is due now, then what is due once the 30 minutes have passed. */
    private List<SentMessage> afterTheDelay() {
        worker.runPending();
        sender.runPending();
        assertThat(telegram.sent()).as("nothing before the delay").isEmpty();
        jdbc.sql("update jobs set run_after = ? where job_type = 'ABSENCE_ALERT'")
                .param(Timestamp.from(Instant.now().minusSeconds(1))).update();
        worker.runPending();
        sender.runPending();
        return telegram.sent();
    }

    private List<SentMessage> to(List<SentMessage> sent, long chat) {
        return sent.stream().filter(m -> m.chatId() == chat).toList();
    }

    @Test
    void theAlertGoesOutThirtyMinutesLaterToLinkedGuardiansOnly() throws Exception {
        save(today, null, "ABSENT_NO_PERMISSION", null, null).andExpect(status().isOk());
        Timestamp runAfter = jdbc.sql("select run_after from jobs where job_type = 'ABSENCE_ALERT'")
                .query(Timestamp.class).single();
        assertThat(Duration.between(Instant.now(), runAfter.toInstant()))
                .isBetween(Duration.ofMinutes(29), Duration.ofMinutes(30));

        List<SentMessage> sent = afterTheDelay();
        assertThat(sent).extracting(SentMessage::chatId).containsExactly(chatEn);
        assertThat(sent.get(0).text()).contains("Dara").contains("7A").contains(today.toString())
                .contains("absent without permission");
    }

    @Test
    void aCorrectionWithinTheDelayCancelsTheAlert() throws Exception {
        save(today, null, "ABSENT_NO_PERMISSION", null, null).andExpect(status().isOk());
        save(today, 0, "LATE", null, null).andExpect(status().isOk());
        assertThat(afterTheDelay()).isEmpty();
    }

    @Test
    void savingAgainNeverSendsTwiceAndKhmerReadersGetKhmer() throws Exception {
        save(today, null, "ABSENT_PERMISSION", null, null).andExpect(status().isOk());
        save(today, 0, "ABSENT_PERMISSION", "ABSENT_NO_PERMISSION", null).andExpect(status().isOk());
        List<SentMessage> sent = afterTheDelay();
        assertThat(to(sent, chatEn)).hasSize(1);
        assertThat(to(sent, chatKm)).hasSize(1);
        assertThat(to(sent, chatKm).get(0).text()).contains("សុខា").contains(KhmerDigits.toKhmer(today.toString()))
                .contains("អវត្តមានគ្មានច្បាប់");

        // a later save (after the alert went out) sends nothing more
        save(today, 1, "ABSENT_NO_PERMISSION", "ABSENT_NO_PERMISSION", "ABSENT_NO_PERMISSION")
                .andExpect(status().isOk());
        telegram.reset();
        jdbc.sql("update jobs set run_after = ? where job_type = 'ABSENCE_ALERT'")
                .param(Timestamp.from(Instant.now().minusSeconds(1))).update();
        worker.runPending();
        sender.runPending();
        assertThat(telegram.sent()).isEmpty();
    }

    @Test
    void anOldDateAndAPresentSheetQueueNothing() throws Exception {
        LocalDate before = today.minusDays(1).getDayOfWeek() == DayOfWeek.SUNDAY ? today.minusDays(2)
                : today.minusDays(1);
        save(before, null, "ABSENT_NO_PERMISSION", null, null).andExpect(status().isOk());
        save(today, null, "LATE", null, null).andExpect(status().isOk());
        assertThat(jdbc.sql("select count(*) from jobs where job_type = 'ABSENCE_ALERT'").query(Long.class).single())
                .isZero();
    }

    @Test
    void savingWorksWhileTelegramIsDownAndTheAlertWaits() throws Exception {
        telegram.answerNext(new TelegramClient.Failed("connection refused"));
        save(today, null, "ABSENT_NO_PERMISSION", null, null).andExpect(status().isOk());
        jdbc.sql("update jobs set run_after = ? where job_type = 'ABSENCE_ALERT'")
                .param(Timestamp.from(Instant.now().minusSeconds(1))).update();
        worker.runPending();
        sender.runPending();
        assertThat(jdbc.sql("select status from notifications where chat_id = ? and kind = 'ABSENCE_ALERT'")
                .param(chatEn).query(String.class).single()).isEqualTo("PENDING");
    }
}
