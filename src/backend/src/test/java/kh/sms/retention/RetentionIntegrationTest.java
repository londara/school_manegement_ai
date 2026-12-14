package kh.sms.retention;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import kh.sms.jobs.FileStore;
import kh.sms.jobs.JobQueue;
import kh.sms.jobs.JobWorker;
import kh.sms.support.TestAccounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

/**
 * 야간 보존 작업: 규칙마다 지워야 할 것만 지우고, 지운 건수를 감사 로그에 남긴다.
 * The nightly retention job: each rule removes exactly what is past its period and nothing else, and each count
 * is recorded in the audit log.
 */
// req: S7-T09, NFR-OPS-RET, FR-OPS-001
@SpringBootTest
@ActiveProfiles("test")
class RetentionIntegrationTest {

    private static final Duration DAY = Duration.ofDays(1);

    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private JobQueue jobs;
    @Autowired
    private JobWorker worker;
    @Autowired
    private FileStore files;

    private TestAccounts data;
    private long school;
    private long user;
    private Instant now;

    @BeforeEach
    void setUp() {
        data = new TestAccounts(jdbc, passwords);
        school = data.school(data.district());
        user = data.user(TestAccounts.unique("ret.user"), false, null, null, null);
        now = Instant.now();
    }

    private Timestamp ago(long days) {
        return Timestamp.from(now.minus(DAY.multipliedBy(days)));
    }

    private Timestamp ahead(long days) {
        return Timestamp.from(now.plus(DAY.multipliedBy(days)));
    }

    private String runJob() {
        long id = jobs.enqueueAt(RetentionJob.TYPE, null, new RetentionJob.Payload(), null);
        worker.runPending();
        assertThat(jdbc.sql("select status from jobs where id = ?").param(id).query(String.class).single())
                .isEqualTo("SUCCEEDED");
        return jdbc.sql("select result from jobs where id = ?").param(id).query(String.class).single();
    }

    private boolean exists(String table, long id) {
        return jdbc.sql("select count(*) from " + table + " where id = ?").param(id).query(Integer.class).single() > 0;
    }

    private long notification(Timestamp createdAt) {
        jdbc.sql("insert into notifications (user_id, channel, priority, kind, message, status, created_at) "
                + "values (?, 'IN_APP', 1, 'ANNOUNCEMENT', 'x', 'SENT', ?)").params(user, createdAt).update();
        return jdbc.sql("select max(id) from notifications where user_id = ?").param(user).query(Long.class).single();
    }

    private long loginRow(Timestamp createdAt) {
        String tried = TestAccounts.unique("ret.login");
        jdbc.sql("insert into login_history (user_id, username_tried, success, created_at) values (?, ?, true, ?)")
                .params(user, tried, createdAt).update();
        return jdbc.sql("select id from login_history where username_tried = ?").param(tried).query(Long.class)
                .single();
    }

    private long session(Timestamp expiresAt, Timestamp revokedAt) {
        String hash = UUID.randomUUID().toString().replace("-", "") + "00000000000000000000000000000000";
        jdbc.sql("insert into user_sessions (user_id, family_id, refresh_token_hash, expires_at, revoked_at) "
                + "values (?, ?, ?, ?, ?)").params(user, UUID.randomUUID(), hash, expiresAt, revokedAt).update();
        return jdbc.sql("select id from user_sessions where refresh_token_hash = ?").param(hash).query(Long.class)
                .single();
    }

    private long code(Timestamp expiresAt) {
        jdbc.sql("insert into verification_codes (user_id, purpose, code_hash, expires_at) "
                + "values (?, 'PASSWORD_RESET', ?, ?)").params(user, "c".repeat(64), expiresAt).update();
        return jdbc.sql("select max(id) from verification_codes where user_id = ?").param(user).query(Long.class)
                .single();
    }

    private long file(String purpose, Timestamp createdAt, Timestamp expiresAt) {
        String key = "retention-test/" + UUID.randomUUID();
        files.put(key, "content".getBytes(StandardCharsets.UTF_8), "text/plain");
        jdbc.sql("insert into files (storage_key, file_name, content_type, size_bytes, sha256, purpose, school_id, "
                        + "created_at, expires_at) values (?, 'f.txt', 'text/plain', 7, ?, ?, ?, ?, ?)")
                .params(key, "a".repeat(64), purpose, school, createdAt, expiresAt).update();
        return jdbc.sql("select id from files where storage_key = ?").param(key).query(Long.class).single();
    }

    private long seenUpdate(Timestamp seenAt) {
        long updateId = System.nanoTime();
        jdbc.sql("insert into telegram_seen_updates (bot, update_id, seen_at) values (9, ?, ?)").params(updateId, seenAt)
                .update();
        return jdbc.sql("select id from telegram_seen_updates where bot = 9 and update_id = ?").param(updateId)
                .query(Long.class).single();
    }

    private String keyOf(long fileId) {
        return jdbc.sql("select storage_key from files where id = ?").param(fileId).query(String.class).single();
    }

    @Test
    void eachRuleRemovesExactlyWhatIsPastItsPeriod() {
        long oldNotification = notification(ago(370));
        long newNotification = notification(ago(300));
        long oldLogin = loginRow(ago(370));
        long newLogin = loginRow(ago(300));
        long expiredSession = session(ago(40), null);
        long revokedSession = session(ahead(5), ago(40));
        long recentSession = session(ago(10), null);
        long liveSession = session(ahead(5), null);
        long oldCode = code(ago(40));
        long recentCode = code(ago(10));
        long oldUpload = file("IMPORT_UPLOAD", ago(40), null);
        String oldUploadKey = keyOf(oldUpload);
        long recentUpload = file("IMPORT_UPLOAD", ago(10), null);
        long template = file("TEMPLATE", ago(400), null);
        long expiredExport = file("EXPORT", ago(1), ago(0));
        long oldUpdate = seenUpdate(ago(3));
        long recentUpdate = seenUpdate(ago(1));
        // a finished export job that still points at its expired file
        long jobId = jobs.enqueueAt("RETENTION_TEST_HOLDER", null, new RetentionJob.Payload(), ahead(365).toInstant());
        jdbc.sql("update jobs set status = 'SUCCEEDED', result_file_id = ? where id = ?").params(expiredExport, jobId)
                .update();

        String result = runJob();

        assertThat(exists("notifications", oldNotification)).isFalse();
        assertThat(exists("notifications", newNotification)).isTrue();
        assertThat(exists("login_history", oldLogin)).isFalse();
        assertThat(exists("login_history", newLogin)).isTrue();
        assertThat(exists("user_sessions", expiredSession)).isFalse();
        assertThat(exists("user_sessions", revokedSession)).isFalse();
        assertThat(exists("user_sessions", recentSession)).isTrue();
        assertThat(exists("user_sessions", liveSession)).isTrue();
        assertThat(exists("verification_codes", oldCode)).isFalse();
        assertThat(exists("verification_codes", recentCode)).isTrue();
        assertThat(exists("files", oldUpload)).isFalse();
        assertThat(exists("files", recentUpload)).isTrue();
        assertThat(exists("files", template)).isTrue();
        assertThat(exists("files", expiredExport)).isFalse();
        assertThat(exists("telegram_seen_updates", oldUpdate)).isFalse();      // CX-3-04: two days are kept
        assertThat(exists("telegram_seen_updates", recentUpdate)).isTrue();
        assertThat(jdbc.sql("select count(*) from jobs where id = ? and result_file_id is null").param(jobId)
                .query(Integer.class).single()).isEqualTo(1);
        // the stored content goes with the row
        assertThatThrownBy(() -> files.open(oldUploadKey).close()).isInstanceOf(Exception.class);
        try (var in = files.open(keyOf(recentUpload))) {
            assertThat(in.readAllBytes()).isNotEmpty();
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }

        // every rule is recorded as a count, the same count the job reports — no names, no IDs
        for (String[] rule : new String[][] {{"notifications", "notifications"}, {"login_history", "loginHistory"},
                {"user_sessions", "sessions"}, {"verification_codes", "codes"}, {"files", "files"},
                {"guardians", "guardianContacts"}, {"telegram_seen_updates", "telegramUpdates"}}) {
            String logged = jdbc.sql("select cast(new_data as varchar) from audit_logs where action = 'RETENTION' "
                    + "and table_name = ? order by id desc limit 1").param(rule[0]).query(String.class).single();
            Integer reported = JsonPath.read(result, "$." + rule[1]);
            assertThat((Integer) JsonPath.read(logged, "$.removed")).as(rule[0]).isEqualTo(reported);
        }
        assertThat(jdbc.sql("select count(*) from audit_logs where action = 'RETENTION' and (record_id is not null "
                + "or old_data is not null)").query(Integer.class).single()).isZero();
        assertThat((Integer) JsonPath.read(result, "$.sessions")).isGreaterThanOrEqualTo(2);
        assertThat((Integer) JsonPath.read(result, "$.files")).isGreaterThanOrEqualTo(2);
    }

    @Test
    void aGuardiansContactGoesOneYearAfterTheLastStudentLeft() {
        LocalDate today = LocalDate.now();
        String year = TestAccounts.unique("RT").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .params(year, today.minusDays(700), today.plusDays(100)).update();
        long yearId = jdbc.sql("select id from academic_years where name = ?").param(year).query(Long.class).single();
        jdbc.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 7, '7R')")
                .params(school, yearId).update();
        long classId = jdbc.sql("select id from classes where school_id = ? and academic_year_id = ?")
                .params(school, yearId).query(Long.class).single();

        long leftLongAgo = guardian(true);
        link(leftLongAgo, student(classId, "DROPPED_OUT", today.minusDays(400)));
        long leftRecently = guardian(false);
        link(leftRecently, student(classId, "DROPPED_OUT", today.minusDays(100)));
        long oneStillHere = guardian(false);
        link(oneStillHere, student(classId, "DROPPED_OUT", today.minusDays(400)));
        link(oneStillHere, student(classId, "ACTIVE", null));
        long noStudents = guardian(false);
        // S7-SEC-04: a younger child registered but not in a class yet keeps the family's contact
        long youngerNotInClass = guardian(false);
        link(youngerNotInClass, student(classId, "DROPPED_OUT", today.minusDays(400)));
        long younger = student(classId, "ACTIVE", null);
        jdbc.sql("delete from enrollments where student_id = ?").param(younger).update();
        link(youngerNotInClass, younger);
        long loginOfFirst = jdbc.sql("select user_id from guardians where id = ?").param(leftLongAgo)
                .query(Long.class).single();

        runJob();

        assertThat(phone(leftLongAgo)).isNull();
        assertThat(jdbc.sql("select count(*) from users where id = ? and phone is null and telegram_chat_id is null")
                .param(loginOfFirst).query(Integer.class).single()).isEqualTo(1);
        // the records stay: only the contact data goes
        assertThat(exists("guardians", leftLongAgo)).isTrue();
        assertThat(jdbc.sql("select count(*) from users where id = ?").param(loginOfFirst).query(Integer.class)
                .single()).isEqualTo(1);
        assertThat(phone(leftRecently)).isEqualTo("012999888");
        assertThat(phone(oneStillHere)).isEqualTo("012999888");
        assertThat(phone(noStudents)).isEqualTo("012999888");
        assertThat(phone(youngerNotInClass)).isEqualTo("012999888");
    }

    private long guardian(boolean withLogin) {
        Long login = null;
        if (withLogin) {
            login = data.user(TestAccounts.unique("ret.parent"), false, null, null, null);
            jdbc.sql("update users set telegram_chat_id = ? where id = ?").params(System.nanoTime(), login).update();
        }
        String name = TestAccounts.unique("G");
        jdbc.sql("insert into guardians (name_kh, name_latin, phone, user_id, registered_school_id) "
                + "values ('អាណាព្យាបាល', ?, '012999888', ?, ?)").params(name, login, school).update();
        return jdbc.sql("select id from guardians where name_latin = ?").param(name).query(Long.class).single();
    }

    private long student(long classId, String status, LocalDate leftOn) {
        String code = TestAccounts.unique("RET").toUpperCase();
        jdbc.sql("insert into students (student_code, school_id, name_kh, name_latin, gender, date_of_birth) "
                + "values (?, ?, 'សិស្ស', 'Student', 'F', date '2010-01-01')").params(code, school).update();
        long id = jdbc.sql("select id from students where student_code = ?").param(code).query(Long.class).single();
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on, status, left_on, "
                        + "leave_reason) values (?, ?, ?, ?, ?, ?, ?)")
                .params(id, classId, school, LocalDate.now().minusDays(600), status, leftOn,
                        leftOn == null ? null : "Moved away")
                .update();
        return id;
    }

    private void link(long guardianId, long studentId) {
        jdbc.sql("insert into student_guardians (student_id, guardian_id, relationship) values (?, ?, 'MOTHER')")
                .params(studentId, guardianId).update();
    }

    private String phone(long guardianId) {
        return jdbc.sql("select phone from guardians where id = ?").param(guardianId).query(String.class).list().get(0);
    }
}
