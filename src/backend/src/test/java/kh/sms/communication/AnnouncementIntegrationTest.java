package kh.sms.communication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.time.LocalDate;
import java.util.List;
import kh.sms.communication.telegram.TelegramClient;
import kh.sms.communication.telegram.TelegramSender;
import kh.sms.jobs.JobWorker;
import kh.sms.shared.redis.InMemoryFastStore;
import kh.sms.support.RecordingTelegramClient;
import kh.sms.support.RecordingTelegramClient.SentMessage;
import kh.sms.support.TestAccounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 공지와 앱 알림: 대상·대상층, 범위 확인, 텔레그램 발송, 수정·삭제, 종 아이콘.
 * Announcements and in-app notifications: who sees what (target and audience), who may write where, the Telegram
 * fan-out, edit and remove, the parent summary, and my notifications (list, unread, mark read).
 */
// req: S6-T08, FR-COM-001..003, BR-063, API-COM-01..05, API-PAR-02, TC-009-01
@SpringBootTest(properties = "app.telegram.per-chat-interval=1ms")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AnnouncementIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private InMemoryFastStore store;
    @Autowired
    private JobWorker worker;
    @Autowired
    private TelegramSender sender;
    @Autowired
    private RecordingTelegramClient telegram;

    private TestAccounts data;
    private long district;
    private long otherDistrict;
    private long schoolA;
    private long schoolC;
    private long yearId;
    private long class7A;
    private long class7B;
    private Cookie director;
    private Cookie teacher;
    private Cookie officer;
    private Cookie otherTeacher;
    private Cookie parent7A;
    private Cookie parent7B;
    private long parent7AId;
    private long child7A;
    private long chat7A;
    private long chat7B;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        telegram.reset();
        jdbc.sql("delete from jobs").update();
        jdbc.sql("update notifications set status = 'CANCELLED' where status = 'PENDING'").update();
        data = new TestAccounts(jdbc, passwords);
        district = data.district();
        otherDistrict = data.district();
        schoolA = data.school(district);
        schoolC = data.school(otherDistrict);
        LocalDate today = LocalDate.now();
        String year = TestAccounts.unique("Y").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .params(year, today.minusDays(100), today.plusDays(200)).update();
        yearId = jdbc.sql("select id from academic_years where name = ?").param(year).query(Long.class).single();
        class7A = createClass(schoolA, "7A");
        class7B = createClass(schoolA, "7B");
        long class7C = createClass(schoolC, "7A");

        director = login("SCHOOL_DIRECTOR", "SCHOOL", schoolA);
        teacher = login("TEACHER", "SCHOOL", schoolA);
        otherTeacher = login("TEACHER", "SCHOOL", schoolC);
        officer = login("DISTRICT_OFFICER", "DISTRICT", district);

        long base = 400_000_000_000L + (System.nanoTime() % 1_000_000_000L) * 10;
        chat7A = base + 1;
        chat7B = base + 2;
        String p = TestAccounts.unique("ann.p7a");
        parent7AId = parent(p, chat7A, enroll(schoolA, class7A));
        child7A = jdbc.sql("select sg.student_id from student_guardians sg join guardians g on g.id = sg.guardian_id "
                + "where g.user_id = ?").param(parent7AId).query(Long.class).single();
        parent7A = TestAccounts.cookies(mvc, p)[0];
        String q = TestAccounts.unique("ann.p7b");
        parent(q, chat7B, enroll(schoolA, class7B));
        parent7B = TestAccounts.cookies(mvc, q)[0];
        parent(TestAccounts.unique("ann.p7c"), null, enroll(schoolC, class7C));
    }

    private Cookie login(String role, String scope, long scopeId) throws Exception {
        String n = TestAccounts.unique("ann." + role.toLowerCase());
        data.user(n, false, role, scope, scopeId);
        return TestAccounts.cookies(mvc, n)[0];
    }

    private long createClass(long school, String name) {
        jdbc.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 7, ?)")
                .params(school, yearId, name).update();
        return jdbc.sql("select id from classes where school_id = ? and name = ?").params(school, name)
                .query(Long.class).single();
    }

    private long enroll(long school, long classId) {
        String code = TestAccounts.unique("TMP-AN");
        jdbc.sql("insert into students (student_code, school_id, name_kh, gender, date_of_birth) "
                + "values (?, ?, 'កូន', 'F', date '2014-01-01')").params(code, school).update();
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) select id, ?, ?, ? "
                + "from students where student_code = ?").params(classId, school, LocalDate.now().minusDays(50), code)
                .update();
        return jdbc.sql("select id from students where student_code = ?").param(code).query(Long.class).single();
    }

    private long parent(String username, Long chat, long student) {
        long user = data.user(username, false, "PARENT", "SELF", null);
        jdbc.sql("update users set telegram_chat_id = ? where id = ?").params(chat, user).update();
        jdbc.sql("insert into guardians (name_kh, registered_school_id, user_id) values (?, ?, ?)")
                .params(username, jdbc.sql("select school_id from students where id = ?").param(student)
                        .query(Long.class).single(), user).update();
        jdbc.sql("insert into student_guardians (student_id, guardian_id, relationship) "
                + "select ?, id, 'MOTHER' from guardians where user_id = ?").params(student, user).update();
        return user;
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Cookie who, String body) throws Exception {
        return mvc.perform(request.with(csrf()).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .contentType(MediaType.APPLICATION_JSON).content(body == null ? "{}" : body));
    }

    private ResultActions create(Cookie who, String target, String audience, String title, boolean telegram)
            throws Exception {
        return send(post("/api/v1/announcements"), who, "{" + target + (target.isEmpty() ? "" : ",")
                + "\"audience\":\"" + audience + "\",\"title\":\"" + title + "\",\"body\":\"Body of " + title
                + "\",\"sendTelegram\":" + telegram + "}");
    }

    private String created(Cookie who, String target, String audience, String title, boolean telegram)
            throws Exception {
        return JsonPath.read(create(who, target, audience, title, telegram).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
    }

    private ResultActions forMe(Cookie who) throws Exception {
        return mvc.perform(get("/api/v1/announcements").cookie(who)).andExpect(status().isOk());
    }

    private void drain() throws InterruptedException {
        worker.runPending();
        for (int i = 0; i < 5; i++) {
            sender.runPending();
            Thread.sleep(5);
        }
    }

    @Test
    void parentsOf7AOnlySeeTheParentsAnnouncementOf7A() throws Exception {
        String title = TestAccounts.unique("Meeting 7A");
        created(director, "\"classId\":" + class7A, "PARENTS", title, true);

        forMe(parent7A).andExpect(jsonPath("$[*].title", hasItem(title)));
        forMe(parent7B).andExpect(jsonPath("$[*].title", not(hasItem(title))));
        forMe(teacher).andExpect(jsonPath("$[*].title", not(hasItem(title))));     // staff are not the audience
        forMe(otherTeacher).andExpect(jsonPath("$[*].title", not(hasItem(title))));

        // Telegram: only the linked parent of 7A, at the lowest priority
        drain();
        assertThat(telegram.sent()).filteredOn(m -> m.chatId() == chat7A).extracting(SentMessage::text)
                .containsExactly(title + "\n\nBody of " + title);
        assertThat(telegram.sent()).noneMatch(m -> m.chatId() == chat7B);
        assertThat(jdbc.sql("select priority from notifications where chat_id = ? and kind = 'ANNOUNCEMENT'")
                .param(chat7A).query(Integer.class).single()).isEqualTo(3);

        // the parent home shows it (API-PAR-02)
        mvc.perform(get("/api/v1/me/children/" + child7A + "/summary").cookie(parent7A))
                .andExpect(status().isOk()).andExpect(jsonPath("$.announcements[0].title").value(title));
    }

    @Test
    void aSchoolAnnouncementIsSavedWhileTelegramIsDown() throws Exception {
        telegram.answerNext(new TelegramClient.Failed("connection refused"));
        String title = TestAccounts.unique("Holiday");
        created(director, "\"schoolId\":" + schoolA, "ALL", title, true);
        drain();
        forMe(parent7B).andExpect(jsonPath("$[*].title", hasItem(title)));
        forMe(teacher).andExpect(jsonPath("$[*].title", hasItem(title)));
        // one message failed and waits for a retry; nothing is lost
        assertThat(jdbc.sql("select count(*) from notifications where kind = 'ANNOUNCEMENT' and chat_id in (?, ?)")
                .params(chat7A, chat7B).query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void everyoneWritesOnlyInsideTheirScope() throws Exception {
        // a school outside my scope does not exist for me; an area outside it is forbidden
        create(director, "\"schoolId\":" + schoolC, "ALL", "x", false).andExpect(status().isNotFound());
        create(director, "\"districtId\":" + district, "ALL", "x", false).andExpect(status().isForbidden());
        create(director, "\"provinceId\":12", "ALL", "x", false).andExpect(status().isForbidden());
        create(director, "", "ALL", "x", false).andExpect(status().isForbidden());
        create(teacher, "\"schoolId\":" + schoolA, "ALL", "x", false).andExpect(status().isForbidden());
        create(officer, "\"districtId\":" + otherDistrict, "ALL", "x", false).andExpect(status().isForbidden());
        create(director, "\"schoolId\":" + schoolA, "NOBODY", "x", false).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("audience"));
        create(director, "\"schoolId\":" + schoolA + ",\"districtId\":" + district, "ALL", "x", false)
                .andExpect(status().isUnprocessableContent());

        // the district officer writes to the district: its schools' staff see it, other districts do not
        String title = TestAccounts.unique("District staff");
        created(officer, "\"districtId\":" + district, "STAFF", title, false);
        forMe(teacher).andExpect(jsonPath("$[*].title", hasItem(title)));
        forMe(otherTeacher).andExpect(jsonPath("$[*].title", not(hasItem(title))));
        forMe(parent7A).andExpect(jsonPath("$[*].title", not(hasItem(title))));
        // and may write to a school of the district
        create(officer, "\"schoolId\":" + schoolA, "ALL", "x", false).andExpect(status().isCreated());
        long id = jdbc.sql("select id from announcements where title = ?").param(title).query(Long.class).single();
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'announcements' and action = 'INSERT' "
                + "and record_id = ?").param(id).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void editAndRemoveWithVersionsAndScope() throws Exception {
        String id = created(director, "\"schoolId\":" + schoolA, "PARENTS", TestAccounts.unique("Draft"), false);
        String url = "/api/v1/announcements/" + id;
        send(patch(url), director, "{\"version\":0,\"title\":\"Final\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Final")).andExpect(jsonPath("$.version").value(1));
        send(patch(url), director, "{\"version\":0,\"title\":\"Late\"}").andExpect(status().isConflict());
        send(patch(url), login("SCHOOL_DIRECTOR", "SCHOOL", schoolC), "{\"version\":1,\"title\":\"x\"}")
                .andExpect(status().isNotFound());
        send(patch(url), teacher, "{\"version\":1,\"title\":\"x\"}").andExpect(status().isForbidden());
        forMe(parent7A).andExpect(jsonPath("$[*].title", hasItem("Final")));

        // the district officer may remove it (inside the district); then nobody sees it
        send(delete(url), officer, null).andExpect(status().isNoContent());
        forMe(parent7A).andExpect(jsonPath("$[*].id", not(hasItem(id))));
        send(delete(url), director, null).andExpect(status().isNotFound());
        assertThat(jdbc.sql("select action from audit_logs where table_name = 'announcements' and record_id = ? "
                + "order by id").param(Long.parseLong(id)).query(String.class).list())
                .containsExactly("INSERT", "UPDATE", "DELETE");
        mvc.perform(get("/api/v1/announcements").param("view", "managed").cookie(officer)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/announcements").param("view", "managed").cookie(teacher))
                .andExpect(status().isForbidden());
    }

    // req: S7-T03 (RA-6-05) — a national announcement is sent by one job per province, each parent once
    @Test
    void aNationalAnnouncementIsSentOneProvinceAtATime() throws Exception {
        Cookie ministry = login("MINISTRY_OFFICER", "NATIONAL", 0);
        String title = TestAccounts.unique("Nationwide");
        String id = created(ministry, "", "PARENTS", title, true);
        drain();
        long provinces = jdbc.sql("select count(*) from provinces").query(Long.class).single();
        assertThat(jdbc.sql("select count(*) from jobs where job_type = 'ANNOUNCEMENT_TELEGRAM' and status = 'SUCCEEDED'")
                .query(Long.class).single()).isEqualTo(1 + provinces);
        assertThat(jdbc.sql("select count(*) from notifications where related_type = 'announcements' and related_id = ? "
                + "and chat_id = ?").params(Long.parseLong(id), chat7A).query(Long.class).single()).isEqualTo(1);
        assertThat(telegram.sent()).filteredOn(m -> m.chatId() == chat7A).extracting(SentMessage::text)
                .containsExactly(title + "\n\nBody of " + title);
        // a teacher is not the audience
        forMe(teacher).andExpect(jsonPath("$[*].title", not(hasItem(title))));
        // removed again: every family of the shared test database would see it in other tests
        send(delete("/api/v1/announcements/" + id), ministry, null).andExpect(status().isNoContent());
    }

    // req: S7-T03 (review minor 6) — the author loses edit rights together with the scope
    @Test
    void theAuthorCannotEditAfterLosingTheScope() throws Exception {
        String n = TestAccounts.unique("ann.moved");
        long user = data.user(n, false, "SCHOOL_DIRECTOR", "SCHOOL", schoolA);
        String id = created(TestAccounts.cookies(mvc, n)[0], "\"schoolId\":" + schoolA, "ALL",
                TestAccounts.unique("Before the move"), false);
        // moved to school C
        jdbc.sql("update user_roles set school_id = ? where user_id = ?").params(schoolC, user).update();
        Cookie moved = TestAccounts.cookies(mvc, n)[0];
        send(patch("/api/v1/announcements/" + id), moved, "{\"version\":0,\"title\":\"x\"}")
                .andExpect(status().isNotFound());
        send(delete("/api/v1/announcements/" + id), moved, null).andExpect(status().isNotFound());
        assertThat(jdbc.sql("select title from announcements where id = ? and removed_at is null")
                .param(Long.parseLong(id)).query(String.class).single()).startsWith("Before the move");
    }

    // req: S7-T03 (review minor 8), API-PAR-02/05 — the parent's home shows parents' announcements, the student's
    // home students' ones
    @Test
    void parentAndStudentHomesShowOnlyTheirOwnAudience() throws Exception {
        String n = TestAccounts.unique("ann.student");
        long user = data.user(n, false, "STUDENT", "SELF", null);
        jdbc.sql("update students set user_id = ? where id = ?").params(user, child7A).update();
        Cookie student = TestAccounts.cookies(mvc, n)[0];
        String forParents = TestAccounts.unique("Parents only");
        String forStudents = TestAccounts.unique("Students only");
        created(director, "\"classId\":" + class7A, "PARENTS", forParents, false);
        created(director, "\"classId\":" + class7A, "STUDENTS", forStudents, false);

        mvc.perform(get("/api/v1/me/children/" + child7A + "/summary").cookie(parent7A)).andExpect(status().isOk())
                .andExpect(jsonPath("$.announcements[*].title", hasItem(forParents)))
                .andExpect(jsonPath("$.announcements[*].title", not(hasItem(forStudents))));
        mvc.perform(get("/api/v1/me/student").cookie(student)).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.announcements[*].title", hasItem(forStudents)))
                .andExpect(jsonPath("$.summary.announcements[*].title", not(hasItem(forParents))));
    }

    @Test
    void myNotificationsAndMarkingThemRead() throws Exception {
        List<Long> mine = List.of(inApp(parent7AId, "one"), inApp(parent7AId, "two"));
        String other = TestAccounts.unique("ann.other");
        long otherUser = data.user(other, false, "PARENT", "SELF", null);
        long notMine = inApp(otherUser, "secret");
        created(director, "\"schoolId\":" + schoolA, "PARENTS", TestAccounts.unique("Bell"), false);

        mvc.perform(get("/api/v1/me/notifications").cookie(parent7A)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].message").value("two"))
                .andExpect(jsonPath("$.items[1].message").value("one"))
                .andExpect(jsonPath("$.unread").value(2))
                .andExpect(jsonPath("$.announcements").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.items[*].message", not(hasItem("secret"))));
        // someone else's ID is ignored
        send(post("/api/v1/me/notifications/read"), parent7A, "{\"ids\":[" + mine.get(0) + "," + notMine + "]}")
                .andExpect(status().isNoContent());
        assertThat(jdbc.sql("select read_at is null from notifications where id = ?").param(notMine)
                .query(Boolean.class).single()).isTrue();
        mvc.perform(get("/api/v1/me/notifications").cookie(parent7A)).andExpect(jsonPath("$.unread").value(1));
        send(post("/api/v1/me/notifications/read"), parent7A, "{\"all\":true}").andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/me/notifications").cookie(parent7A)).andExpect(jsonPath("$.unread").value(0))
                .andExpect(jsonPath("$.announcements").value(0))
                .andExpect(jsonPath("$.items[0].read").value(true));
    }

    @Test
    void removingAnAnnouncementStopsItsUnsentTelegramMessages() throws Exception {
        String title = TestAccounts.unique("Wrong date");
        String id = created(director, "\"schoolId\":" + schoolA, "PARENTS", title, true);
        worker.runPending();                       // the fan-out queues the messages; none sent yet
        assertThat(jdbc.sql("select count(*) from notifications where related_type = 'announcements' "
                + "and related_id = ? and status = 'PENDING'").param(Long.parseLong(id)).query(Long.class).single())
                .isPositive();

        send(delete("/api/v1/announcements/" + id), director, null).andExpect(status().isNoContent());

        // review M2: what was not sent yet is cancelled, so parents never get a removed announcement
        assertThat(jdbc.sql("select count(*) from notifications where related_type = 'announcements' "
                + "and related_id = ? and status = 'PENDING'").param(Long.parseLong(id)).query(Long.class).single())
                .isZero();
        drain();
        assertThat(telegram.sent()).noneMatch(m -> m.text().contains(title));
    }

    @Test
    void readingAnnouncementsClearsOnlyTheirCount() throws Exception {
        inApp(parent7AId, "unread result");
        created(director, "\"schoolId\":" + schoolA, "PARENTS", TestAccounts.unique("Seen"), false);
        mvc.perform(get("/api/v1/me/notifications").cookie(parent7A))
                .andExpect(jsonPath("$.announcements").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

        // review M3: opening the announcements list marks them seen; other notifications stay unread
        send(post("/api/v1/me/notifications/read"), parent7A, "{\"announcements\":true}")
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/me/notifications").cookie(parent7A))
                .andExpect(jsonPath("$.announcements").value(0))
                .andExpect(jsonPath("$.unread").value(1));
    }

    private long inApp(long user, String message) {
        jdbc.sql("insert into notifications (user_id, channel, priority, kind, message, status, dedupe_key, "
                + "send_after, created_at, sent_at) values (?, 'IN_APP', 2, 'RESULTS_READY', ?, 'SENT', ?, "
                + "current_timestamp, current_timestamp, current_timestamp)")
                .params(user, message, TestAccounts.unique("t")).update();
        return jdbc.sql("select max(id) from notifications where user_id = ?").param(user).query(Long.class).single();
    }
}
