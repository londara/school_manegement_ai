package kh.sms.scores;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import kh.sms.communication.telegram.TelegramSender;
import kh.sms.jobs.JobWorker;
import kh.sms.support.RecordingTelegramClient;
import kh.sms.support.RecordingTelegramClient.SentMessage;
import kh.sms.shared.redis.InMemoryFastStore;
import kh.sms.support.FakePdfRenderer;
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

/**
 * 성적 계산·석차 통합 테스트 (손으로 계산한 기대값).
 * Result calculation end to end: lock required, the job writes results idempotently, the ranking list shows ties
 * 1, 2, 2, 4 and mentions, missing scores fail the job, one calculation per school, semester and year formulas,
 * a school-wide run that skips an incomplete class. Expected values are worked out by hand in the comments.
 *
 * <p>Two subjects: A (max 20, coefficient 2) and B (max 20, coefficient 1) → Σ(max × coef) = 60, Σ coef = 3.
 * <pre>
 * December test   s1: A 16, B 10 → 42 → 14.00 (70 %)   s2: A 15, B 12 → 42 → 14.00 (70 %)
 *                 s3: A 18, B 15 → 51 → 17.00 (85 %)   s4: A absent, B 9 → 9 → 3.00 (15 %)
 *                 ranks: s3 1, s1 2, s2 2, s4 4
 * Semester 1 exam s1 10/10 → 10.00, s2 20/20 → 20.00, s3 12/6 → 10.00, s4 6/6 → 6.00
 * Semester 1      (Dec + exam) ÷ 2: s1 12.00, s2 17.00, s3 13.50, s4 4.50 → s2 1, s3 2, s1 3, s4 4
 * Semester 2 exam everyone 20/20 → 20.00 (no monthly test: the exam alone)
 * Year            (S1 + S2) ÷ 2: s1 16.00, s2 18.50, s3 16.75, s4 12.25 → s2, s3, s1, s4
 * </pre>
 */
// req: FR-RES-001..005, FR-PAR-002, BR-034..040, BR-051, API-RES-01..09, S4-T05, S5-T04..T06
@SpringBootTest(properties = "app.telegram.per-chat-interval=1ms")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ResultApiIntegrationTest {

    private static final LocalDate START = LocalDate.of(2093, 11, 1);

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
    private long school;
    private long year;
    private long semester1;
    private long dec;
    private long exam1;
    private long exam2;
    private long subjectA;
    private long subjectB;
    private long classA;
    private long classB;
    private final List<Long> students = new ArrayList<>();
    private Cookie director;
    private long directorId;
    private Cookie teacher;
    private Cookie otherDirector;
    private Cookie homeroom;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        data = new TestAccounts(jdbc, passwords);
        long district = data.district();
        school = data.school(district);
        long otherSchool = data.school(district);
        String name = TestAccounts.unique("R").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .param(name).param(START).param(START.plusMonths(10).minusDays(1)).update();
        year = jdbc.sql("select id from academic_years where name = ?").param(name).query(Long.class).single();
        semester1 = semester(1, START, LocalDate.of(2094, 3, 31));
        long semester2 = semester(2, LocalDate.of(2094, 4, 1), LocalDate.of(2094, 8, 31));
        dec = period(semester1, "MONTHLY_TEST", 12, "December test");
        exam1 = period(semester1, "SEMESTER_EXAM", null, "Semester 1 exam");
        exam2 = period(semester2, "SEMESTER_EXAM", null, "Semester 2 exam");
        subjectA = subject("Subject A");
        subjectB = subject("Subject B");
        jdbc.sql("insert into curriculum_subjects (academic_year_id, grade_id, subject_id, max_score, coefficient, "
                + "sort_order) values (?, 7, ?, 20, 2, 1), (?, 7, ?, 20, 1, 2)").param(year).param(subjectA).param(year).param(subjectB)
                .update();
        // lower secondary (grade 7 = level 2): below 50 % fails
        jdbc.sql("""
                        insert into mention_rules (academic_year_id, level_id, min_percent, max_percent, mention_kh, mention_en,
                                                   letter_grade, is_passing)
                        values (?, 2, 0, 49.99, 'ខ្សោយ', 'Weak', 'F', false), (?, 2, 50, 100, 'ល្អ', 'Pass', 'C', true)""")
                .param(year).param(year).update();
        classA = createClass(school, "7A");
        classB = createClass(school, "7B");
        for (String n : List.of("ក", "ខ", "គ", "ឃ")) {
            students.add(enroll(classA, n));
        }
        enroll(classB, "ង");   // 7B has no scores: incomplete

        String d = TestAccounts.unique("rdir");
        directorId = data.user(d, false, "SCHOOL_DIRECTOR", "SCHOOL", school);
        director = TestAccounts.cookies(mvc, d)[0];
        String t = TestAccounts.unique("rteach");
        data.user(t, false, "TEACHER", "SCHOOL", school);
        teacher = TestAccounts.cookies(mvc, t)[0];
        String od = TestAccounts.unique("rodir");
        data.user(od, false, "SCHOOL_DIRECTOR", "SCHOOL", otherSchool);
        otherDirector = TestAccounts.cookies(mvc, od)[0];
        // the homeroom teacher of 7A (S5-T04 comments)
        String h = TestAccounts.unique("rhome");
        long homeroomUser = data.user(h, false, "TEACHER", "SCHOOL", school);
        String staffCode = TestAccounts.unique("RST");
        jdbc.sql("insert into staff (registered_school_id, staff_code, name_kh, user_id) values (?, ?, 'គ្រូ', ?)")
                .param(school).param(staffCode).param(homeroomUser).update();
        long staffId = jdbc.sql("select id from staff where staff_code = ?").param(staffCode).query(Long.class).single();
        jdbc.sql("insert into school_staff (school_id, staff_id, position, start_date) values (?, ?, 'TEACHER', ?)")
                .param(school).param(staffId).param(START.minusYears(1)).update();
        jdbc.sql("update classes set homeroom_staff_id = ? where id = ?").param(staffId).param(classA).update();
        homeroom = TestAccounts.cookies(mvc, h)[0];

        scores(dec, new String[][] {{"16", "10"}, {"15", "12"}, {"18", "15"}, {null, "9"}});
        scores(exam1, new String[][] {{"10", "10"}, {"20", "20"}, {"12", "6"}, {"6", "6"}});
        scores(exam2, new String[][] {{"20", "20"}, {"20", "20"}, {"20", "20"}, {"20", "20"}});
    }

    private long semester(int number, LocalDate start, LocalDate end) {
        jdbc.sql("insert into semesters (academic_year_id, number, start_date, end_date) values (?, ?, ?, ?)")
                .param(year).param(number).param(start).param(end).update();
        return jdbc.sql("select id from semesters where academic_year_id = ? and number = ?").param(year).param(number)
                .query(Long.class).single();
    }

    private long period(long semesterId, String type, Integer month, String nameEn) {
        jdbc.sql("""
                        insert into assessment_periods (academic_year_id, semester_id, period_type, period_month, name_kh,
                                                        name_en)
                        values (?, ?, ?, ?, ?, ?)""")
                .param(year).param(semesterId).param(type).param(month).param(nameEn).param(nameEn).update();
        return jdbc.sql("select id from assessment_periods where semester_id = ? and name_en = ?").param(semesterId)
                .param(nameEn).query(Long.class).single();
    }

    private long subject(String nameEn) {
        String code = TestAccounts.unique("RS");
        jdbc.sql("insert into subjects (code, name_kh, name_en) values (?, ?, ?)").param(code).param(nameEn)
                .param(nameEn).update();
        return jdbc.sql("select id from subjects where code = ?").param(code).query(Long.class).single();
    }

    private long createClass(long schoolId, String name) {
        jdbc.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 7, ?)")
                .param(schoolId).param(year).param(name).update();
        return jdbc.sql("select id from classes where school_id = ? and academic_year_id = ? and name = ?")
                .param(schoolId).param(year).param(name).query(Long.class).single();
    }

    private long enroll(long classId, String nameKh) {
        String code = TestAccounts.unique("TMP-RS");
        jdbc.sql("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values (?, ?, ?, 'M', "
                + "date '2081-01-01')").param(code).param(school).param(nameKh).update();
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) select id, ?, ?, ? from students "
                + "where student_code = ?").param(classId).param(school).param(START).param(code).update();
        return jdbc.sql("select e.id from enrollments e join students s on s.id = e.student_id where s.student_code = ?")
                .param(code).query(Long.class).single();
    }

    /** Scores of 7A for a period: one row per student, {A, B}; null = absent. */
    private void scores(long periodId, String[][] values) {
        for (long subject : List.of(subjectA, subjectB)) {
            jdbc.sql("""
                            insert into score_sheets (academic_year_id, class_id, school_id, assessment_period_id, subject_id,
                                                      entered_by)
                            values (?, ?, ?, ?, ?, ?)""")
                    .param(year).param(classA).param(school).param(periodId).param(subject).param(directorId).update();
            long sheet = jdbc.sql("select id from score_sheets where class_id = ? and assessment_period_id = ? and "
                    + "subject_id = ?").param(classA).param(periodId).param(subject).query(Long.class).single();
            for (int i = 0; i < students.size(); i++) {
                String v = values[i][subject == subjectA ? 0 : 1];
                jdbc.sql("""
                                insert into scores (academic_year_id, score_sheet_id, school_id, class_id, enrollment_id,
                                                    assessment_period_id, subject_id, score, is_absent)
                                values (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                        .param(year).param(sheet).param(school).param(classA).param(students.get(i)).param(periodId)
                        .param(subject).param(v == null ? null : new BigDecimal(v)).param(v == null).update();
            }
        }
    }

    private ResultActions post(Cookie who, String url, String body) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url).with(csrf())
                .cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en").contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions lock(long periodId) throws Exception {
        return post(director, "/api/v1/schools/" + school + "/assessment-periods/" + periodId + "/lock", "{}")
                .andExpect(status().isOk());
    }

    /** Starts a calculation, runs the worker, and returns the job as JSON. */
    private String calculate(String url, String body) throws Exception {
        String queued = post(director, url, body).andExpect(status().isAccepted()).andReturn().getResponse()
                .getContentAsString();
        String jobId = JsonPath.read(queued, "$.jobId");
        worker.runPending();
        return mvc.perform(get("/api/v1/jobs/" + jobId).cookie(director)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
    }

    private ResultActions ranking(Cookie who, String type, String param, long id) throws Exception {
        return mvc.perform(get("/api/v1/classes/" + classA + "/results").param("resultType", type)
                .param(param, String.valueOf(id)).cookie(who));
    }

    @Test
    void periodRankingHasTiesAndMentions() throws Exception {
        String classUrl = "/api/v1/classes/" + classA + "/results/calculate";
        String body = "{\"resultType\":\"PERIOD\",\"assessmentPeriodId\":" + dec + "}";
        // results only from locked scores
        post(director, classUrl, body)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PERIOD_NOT_LOCKED"))
                .andExpect(jsonPath("$.detail").value("Lock December test before calculating results."));
        lock(dec);
        String job = calculate(classUrl, body);
        assertThat((String) JsonPath.read(job, "$.status")).isEqualTo("SUCCEEDED");
        assertThat((Integer) JsonPath.read(job, "$.result.students")).isEqualTo(4);

        ranking(director, "PERIOD", "assessmentPeriodId", dec)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.calculatedAt").exists())
                .andExpect(jsonPath("$.rows", hasSize(4)))
                .andExpect(jsonPath("$.rows[*].rank", contains(1, 2, 2, 4)))
                .andExpect(jsonPath("$.rows[*].classSize", contains(4, 4, 4, 4)))
                .andExpect(jsonPath("$.rows[0].enrollmentId").value(String.valueOf(students.get(2))))
                .andExpect(jsonPath("$.rows[0].average").value(17.0))
                .andExpect(jsonPath("$.rows[0].total").value(51.0))
                .andExpect(jsonPath("$.rows[0].percent").value(85.0))
                .andExpect(jsonPath("$.rows[0].mentionEn").value("Pass"))
                .andExpect(jsonPath("$.rows[1].average").value(14.0))
                .andExpect(jsonPath("$.rows[2].average").value(14.0))
                .andExpect(jsonPath("$.rows[3].enrollmentId").value(String.valueOf(students.get(3))))
                .andExpect(jsonPath("$.rows[3].average").value(3.0))   // absent from A counts as 0
                .andExpect(jsonPath("$.rows[3].mentionEn").value("Weak"))
                .andExpect(jsonPath("$.rows[3].passing").value(false));

        // calculating again replaces the rows instead of adding to them
        calculate(classUrl, body);
        assertThat(jdbc.sql("select count(*) from student_results where class_id = ? and result_type = 'PERIOD'")
                .param(classA).query(Long.class).single()).isEqualTo(4);
        // a teacher of the school reads the list; another school does not see it
        ranking(teacher, "PERIOD", "assessmentPeriodId", dec).andExpect(jsonPath("$.rows", hasSize(4)));
        ranking(otherDirector, "PERIOD", "assessmentPeriodId", dec).andExpect(status().isNotFound());
    }

    @Test
    void missingScoresFailTheJobAndOnlyTheDirectorCalculates() throws Exception {
        jdbc.sql("delete from scores where enrollment_id = ? and assessment_period_id = ? and subject_id = ?")
                .param(students.get(3)).param(dec).param(subjectB).update();
        lock(dec);
        String classUrl = "/api/v1/classes/" + classA + "/results/calculate";
        String body = "{\"resultType\":\"PERIOD\",\"assessmentPeriodId\":" + dec + "}";
        post(teacher, classUrl, body).andExpect(status().isForbidden());
        post(otherDirector, classUrl, body).andExpect(status().isNotFound());
        String job = calculate(classUrl, body);
        assertThat((String) JsonPath.read(job, "$.status")).isEqualTo("FAILED");
        assertThat((String) JsonPath.read(job, "$.error.code")).isEqualTo("SCORES_INCOMPLETE");
        assertThat((String) JsonPath.read(job, "$.error.message")).contains("Subject B");
        ranking(director, "PERIOD", "assessmentPeriodId", dec).andExpect(jsonPath("$.rows", hasSize(0)))
                .andExpect(jsonPath("$.calculatedAt").doesNotExist());
    }

    @Test
    void oneCalculationPerSchoolAtATime() throws Exception {
        lock(dec);
        String classUrl = "/api/v1/classes/" + classA + "/results/calculate";
        String body = "{\"resultType\":\"PERIOD\",\"assessmentPeriodId\":" + dec + "}";
        post(director, classUrl, body).andExpect(status().isAccepted());
        post(director, "/api/v1/schools/" + school + "/results/calculate", body)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CALCULATION_IN_PROGRESS"));
        // MN-02: nothing is published while a calculation waits (it would replace the published result)
        publish(director).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CALCULATION_IN_PROGRESS"));
        worker.runPending();   // the first one finishes and frees the school
        post(director, classUrl, body).andExpect(status().isAccepted());
        worker.runPending();
    }

    // req: N-07, MN-01 (release review)
    @Test
    void aJobWhoseLockExpiredNeverFreesTheNextCalculation() throws Exception {
        lock(dec);
        String body = "{\"resultType\":\"PERIOD\",\"assessmentPeriodId\":" + dec + "}";
        String queued = post(director, "/api/v1/classes/" + classA + "/results/calculate", body)
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        String jobId = JsonPath.read(queued, "$.jobId");
        String key = "results:calculating:" + school;
        assertThat(store.get(key)).contains(jobId);
        // the job waits in a long queue past the lock's life; the key expires and a new calculation takes it
        store.delete(key);
        store.put(key, "queued", Duration.ofMinutes(30));
        worker.runPending();
        // the old job neither runs beside the new one nor deletes its key: it waits as "busy" and keeps the school
        // lock untouched during the retry (MN-01)
        assertThat(store.get(key)).contains("queued");
        assertThat(jobStatus(jobId)).isEqualTo("QUEUED");
        assertThat(jdbc.sql("select count(*) from student_results where class_id = ?").param(classA)
                .query(Long.class).single()).isZero();
        // the other calculation ends; on its next try the waiting job takes the key back, finishes and frees it
        store.delete(key);
        // the queue reads the test clock, which other tests move: any time in the past is due
        jdbc.sql("update jobs set run_after = timestamp '2000-01-01 00:00:00' where id = ?")
                .param(Long.parseLong(jobId)).update();
        worker.runPending();
        assertThat(jobStatus(jobId)).isEqualTo("SUCCEEDED");
        assertThat(store.get(key)).isEmpty();
    }

    private String jobStatus(String jobId) throws Exception {
        return JsonPath.read(mvc.perform(get("/api/v1/jobs/" + jobId).cookie(director)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.status");
    }

    // req: MN-03 (release review)
    @Test
    void aPeriodUnlockedBeforeTheJobRunsStopsTheCalculation() throws Exception {
        lock(dec);
        String classUrl = "/api/v1/classes/" + classA + "/results/calculate";
        String body = "{\"resultType\":\"PERIOD\",\"assessmentPeriodId\":" + dec + "}";
        String queued = post(director, classUrl, body).andExpect(status().isAccepted()).andReturn().getResponse()
                .getContentAsString();
        jdbc.sql("delete from assessment_period_locks where assessment_period_id = ? and school_id = ?")
                .param(dec).param(school).update();
        worker.runPending();
        String job = mvc.perform(get("/api/v1/jobs/" + JsonPath.read(queued, "$.jobId")).cookie(director))
                .andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(job, "$.status")).isEqualTo("FAILED");
        assertThat((String) JsonPath.read(job, "$.error.code")).isEqualTo("PERIOD_NOT_LOCKED");
        assertThat(publishedRows()).isZero();
        assertThat(jdbc.sql("select count(*) from student_results where class_id = ?").param(classA)
                .query(Long.class).single()).isZero();
        // the school is free again: a final failure releases the calculation lock
        lock(dec);
        post(director, classUrl, body).andExpect(status().isAccepted());
        worker.runPending();
    }

    @Test
    void semesterAndYearForTheWholeSchool() throws Exception {
        String schoolUrl = "/api/v1/schools/" + school + "/results/calculate";
        lock(dec);
        // the semester needs every one of its periods locked
        post(director, schoolUrl, "{\"resultType\":\"SEMESTER\",\"semesterId\":" + semester1 + "}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PERIOD_NOT_LOCKED"));
        lock(exam1);
        String job = calculate(schoolUrl, "{\"resultType\":\"SEMESTER\",\"semesterId\":" + semester1 + "}");
        assertThat((String) JsonPath.read(job, "$.status")).isEqualTo("SUCCEEDED");
        assertThat((Integer) JsonPath.read(job, "$.result.classes")).isEqualTo(2);
        assertThat((Integer) JsonPath.read(job, "$.result.calculated")).isEqualTo(1);
        assertThat((List<String>) JsonPath.read(job, "$.result.incomplete")).singleElement()
                .satisfies(s -> assertThat(s).startsWith("7B: "));
        ranking(director, "SEMESTER", "semesterId", semester1)
                .andExpect(jsonPath("$.rows[*].average", contains(17.0, 13.5, 12.0, 4.5)))
                .andExpect(jsonPath("$.rows[*].rank", contains(1, 2, 3, 4)))
                .andExpect(jsonPath("$.rows[0].enrollmentId").value(String.valueOf(students.get(1))));

        lock(exam2);
        job = calculate(schoolUrl, "{\"resultType\":\"YEAR\",\"academicYearId\":" + year + "}");
        assertThat((String) JsonPath.read(job, "$.status")).isEqualTo("SUCCEEDED");
        mvc.perform(get("/api/v1/classes/" + classA + "/results").param("resultType", "YEAR").cookie(director))
                .andExpect(jsonPath("$.rows[*].average", contains(18.5, 16.75, 16.0, 12.25)))
                .andExpect(jsonPath("$.rows[*].rank", contains(1, 2, 3, 4)));
    }

    // ---------------------------------------------------------------------------------------------
    // S5-T04: publish (API-RES-04), republish after a confirmed recalculation, teacher comment (API-RES-07)
    // ---------------------------------------------------------------------------------------------

    private static final String DEC_BODY_TYPE = "\"resultType\":\"PERIOD\",\"assessmentPeriodId\":";

    private ResultActions publish(Cookie who) throws Exception {
        return post(who, "/api/v1/classes/" + classA + "/results/publish", "{" + DEC_BODY_TYPE + dec + "}");
    }

    private ResultActions comment(Cookie who, String resultId, String text) throws Exception {
        return mvc.perform(patch("/api/v1/student-results/" + resultId + "/comment").with(csrf()).cookie(who)
                .header(HttpHeaders.ACCEPT_LANGUAGE, "en").contentType(MediaType.APPLICATION_JSON)
                .content(text == null ? "{}" : "{\"teacherComment\":\"" + text + "\"}"));
    }

    private String resultIdOf(long enrollment) {
        return String.valueOf(jdbc.sql("select id from student_results where enrollment_id = ? and result_type = "
                + "'PERIOD' and assessment_period_id = ?").param(enrollment).param(dec).query(Long.class).single());
    }

    private long publishedRows() {
        return jdbc.sql("select count(*) from student_results where class_id = ? and published_at is not null")
                .param(classA).query(Long.class).single();
    }

    @Test
    void publishOnlyCurrentResults() throws Exception {
        String classUrl = "/api/v1/classes/" + classA + "/results/calculate";
        publish(director).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PERIOD_NOT_LOCKED"));
        lock(dec);
        publish(director).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESULTS_NOT_CALCULATED"))
                .andExpect(jsonPath("$.detail").value("Please calculate results before publishing."));
        calculate(classUrl, "{" + DEC_BODY_TYPE + dec + "}");
        // a score sheet saved after the calculation (unlocked, corrected, locked again): calculate first
        jdbc.sql("update score_sheets set updated_at = dateadd('HOUR', 1, current_timestamp) where class_id = ? and "
                + "assessment_period_id = ? and subject_id = ?").param(classA).param(dec).param(subjectB).update();
        publish(director).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESULTS_NOT_CALCULATED"));
        jdbc.sql("update score_sheets set updated_at = null where class_id = ?").param(classA).update();

        // only the school's director publishes
        publish(teacher).andExpect(status().isForbidden());
        publish(otherDirector).andExpect(status().isNotFound());
        assertThat(publishedRows()).isZero();
        publish(director).andExpect(status().isOk())
                .andExpect(jsonPath("$.publishCount").value(1))
                .andExpect(jsonPath("$.students").value(4))
                .andExpect(jsonPath("$.publishedAt").exists());
        assertThat(publishedRows()).isEqualTo(4);
        ranking(director, "PERIOD", "assessmentPeriodId", dec).andExpect(jsonPath("$.publishedAt").exists());
        // publishing again changes nothing and is not audited twice
        publish(director).andExpect(status().isOk()).andExpect(jsonPath("$.publishCount").value(1));
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'result_publications' and school_id = ?")
                .param(school).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void recalculatingAPublishedResultNeedsConfirmationAndWithdrawsIt() throws Exception {
        String classUrl = "/api/v1/classes/" + classA + "/results/calculate";
        String body = "{" + DEC_BODY_TYPE + dec + "}";
        lock(dec);
        calculate(classUrl, body);
        String first = resultIdOf(students.get(0));
        comment(homeroom, first, "Works hard").andExpect(status().isOk());
        publish(director).andExpect(status().isOk());
        // a report book PDF made from the published result
        String key = TestAccounts.unique("rb/");
        jdbc.sql("insert into files (storage_key, file_name, content_type, size_bytes, sha256, purpose, school_id) "
                + "values (?, 'rb.pdf', 'application/pdf', 1, ?, 'REPORT_BOOK', ?)")
                .param(key).param("0".repeat(64)).param(school).update();
        long file = jdbc.sql("select id from files where storage_key = ?").param(key).query(Long.class).single();
        jdbc.sql("insert into report_book_files (academic_year_id, school_id, enrollment_id, result_type, "
                + "assessment_period_id, file_id) values (?, ?, ?, 'PERIOD', ?, ?)")
                .param(year).param(school).param(students.get(0)).param(dec).param(file).update();

        post(director, classUrl, body).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESULTS_ALREADY_PUBLISHED"));
        post(director, "/api/v1/schools/" + school + "/results/calculate", body).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESULTS_ALREADY_PUBLISHED"));
        String job = calculate(classUrl, "{" + DEC_BODY_TYPE + dec + ",\"confirmRepublish\":true}");
        assertThat((String) JsonPath.read(job, "$.status")).isEqualTo("SUCCEEDED");

        // withdrawn: families see nothing until it is published again; the comment stays; the old PDF goes
        assertThat(publishedRows()).isZero();
        ranking(director, "PERIOD", "assessmentPeriodId", dec)
                .andExpect(jsonPath("$.publishedAt").doesNotExist())
                .andExpect(jsonPath("$.rows[?(@.enrollmentId == '" + students.get(0) + "')].teacherComment")
                        .value("Works hard"));
        assertThat(jdbc.sql("select count(*) from report_book_files where file_id = ?").param(file).query(Long.class)
                .single()).isZero();
        assertThat(jdbc.sql("select expires_at is not null from files where id = ?").param(file)
                .query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'result_publications' and school_id = ? "
                + "and reason is not null").param(school).query(Long.class).single()).isEqualTo(1);
        // the homeroom teacher may change the comment again before the new publication
        comment(homeroom, resultIdOf(students.get(0)), "Works very hard").andExpect(status().isOk());
        publish(director).andExpect(status().isOk()).andExpect(jsonPath("$.publishCount").value(2));
        assertThat(publishedRows()).isEqualTo(4);
    }

    @Test
    void onlyTheHomeroomTeacherCommentsAndOnlyBeforePublishing() throws Exception {
        lock(dec);
        calculate("/api/v1/classes/" + classA + "/results/calculate", "{" + DEC_BODY_TYPE + dec + "}");
        String id = resultIdOf(students.get(1));
        comment(teacher, id, "x").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_ASSIGNED_TO_CLASS"));
        comment(director, id, "x").andExpect(status().isForbidden());
        comment(otherDirector, id, "x").andExpect(status().isNotFound());
        comment(homeroom, "999999999", "x").andExpect(status().isNotFound());
        comment(homeroom, id, "x".repeat(1001)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].code").value("TOO_LONG"));
        comment(homeroom, id, "  Good progress  ").andExpect(status().isOk())
                .andExpect(jsonPath("$.teacherComment").value("Good progress"));
        comment(homeroom, id, " ").andExpect(status().isOk()).andExpect(jsonPath("$.teacherComment").doesNotExist());
        comment(homeroom, id, "Good progress").andExpect(status().isOk());
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'student_results' and record_id = ?")
                .param(Long.parseLong(id)).query(Long.class).single()).isEqualTo(3);
        publish(director).andExpect(status().isOk());
        comment(homeroom, id, "Changed").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("COMMENT_LOCKED"));
        assertThat(jdbc.sql("select teacher_comment from student_results where id = ?").param(Long.parseLong(id))
                .query(String.class).single()).isEqualTo("Good progress");
    }

    // ---------------------------------------------------------------------------------------------
    // S5-T05: a student's results (API-RES-05) and report book data (API-RES-06), cached once published
    // ---------------------------------------------------------------------------------------------

    /** A parent login linked as guardian to the student of the enrollment. */
    private Cookie parentOf(long enrollment) throws Exception {
        String p = TestAccounts.unique("rpar");
        long user = data.user(p, false, "PARENT", "SELF", null);
        String name = TestAccounts.unique("g");
        jdbc.sql("insert into guardians (name_kh, registered_school_id, user_id) values (?, ?, ?)").param(name)
                .param(school).param(user).update();
        jdbc.sql("insert into student_guardians (student_id, guardian_id, relationship, is_primary) select e.student_id, "
                + "g.id, 'MOTHER', true from enrollments e, guardians g where e.id = ? and g.name_kh = ?")
                .param(enrollment).param(name).update();
        return TestAccounts.cookies(mvc, p)[0];
    }

    private long studentOf(long enrollment) {
        return jdbc.sql("select student_id from enrollments where id = ?").param(enrollment).query(Long.class).single();
    }

    private ResultActions book(Cookie who, long student) throws Exception {
        return mvc.perform(get("/api/v1/students/" + student + "/report-book").param("academicYearId", String.valueOf(year))
                .param("resultType", "PERIOD").param("assessmentPeriodId", String.valueOf(dec))
                .header(HttpHeaders.ACCEPT_LANGUAGE, "en").cookie(who));
    }

    private void absent(long enrollment, LocalDate day, String status) {
        jdbc.sql("insert into attendance_sessions (academic_year_id, class_id, school_id, attendance_date, taken_by) "
                + "values (?, ?, ?, ?, ?)").param(year).param(classA).param(school).param(day).param(directorId).update();
        jdbc.sql("insert into attendance_records (academic_year_id, attendance_session_id, enrollment_id, school_id, "
                + "attendance_date, status) select ?, id, ?, ?, ?, ? from attendance_sessions where class_id = ? and "
                + "attendance_date = ?").param(year).param(enrollment).param(school).param(day).param(status)
                .param(classA).param(day).update();
    }

    @Test
    void reportBookForStaffAndOnlyPublishedForTheFamily() throws Exception {
        long first = studentOf(students.get(0));
        Cookie parent = parentOf(students.get(0));
        Cookie otherParent = parentOf(students.get(1));
        absent(students.get(0), LocalDate.of(2093, 12, 5), "ABSENT_PERMISSION");
        absent(students.get(0), LocalDate.of(2093, 12, 8), "LATE");
        absent(students.get(0), LocalDate.of(2093, 11, 20), "ABSENT_NO_PERMISSION");   // November: not December's
        lock(dec);
        calculate("/api/v1/classes/" + classA + "/results/calculate", "{" + DEC_BODY_TYPE + dec + "}");
        comment(homeroom, resultIdOf(students.get(0)), "Works hard").andExpect(status().isOk());

        // staff see the unpublished book: s1 December A 16, B 10 → 42 → 14.00, rank 2 of 4 (tie)
        book(director, first).andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[*].nameEn", contains("December test")))
                .andExpect(jsonPath("$.subjects[*].nameEn", contains("Subject A", "Subject B")))
                .andExpect(jsonPath("$.subjects[0].marks[0].score").value(16.0))
                .andExpect(jsonPath("$.subjects[0].coefficient").value(2.0))
                .andExpect(jsonPath("$.subjects[1].marks[0].score").value(10.0))
                .andExpect(jsonPath("$.total").value(42.0))
                .andExpect(jsonPath("$.average").value(14.0))
                .andExpect(jsonPath("$.rank").value(2))
                .andExpect(jsonPath("$.classSize").value(4))
                .andExpect(jsonPath("$.mentionEn").value("Pass"))
                .andExpect(jsonPath("$.absences.from").value("2093-12-01"))
                .andExpect(jsonPath("$.absences.to").value("2093-12-31"))
                .andExpect(jsonPath("$.absences.permission").value(1))
                .andExpect(jsonPath("$.absences.noPermission").value(0))
                .andExpect(jsonPath("$.absences.late").value(1))
                .andExpect(jsonPath("$.teacherComment").value("Works hard"))
                .andExpect(jsonPath("$.className").value("7A"))
                .andExpect(jsonPath("$.homeroomTeacher").value("គ្រូ"))
                .andExpect(jsonPath("$.publishedAt").doesNotExist());
        book(otherDirector, first).andExpect(status().isNotFound());
        // the absent student: A absent, B 9
        book(director, studentOf(students.get(3)))
                .andExpect(jsonPath("$.subjects[0].marks[0].absent").value(true))
                .andExpect(jsonPath("$.subjects[0].marks[0].score").doesNotExist());

        // families: nothing before publishing (404, not 403); never another family's child
        book(parent, first).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESULT_NOT_PUBLISHED"));
        book(otherParent, first).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(get("/api/v1/students/" + first + "/results").param("academicYearId", String.valueOf(year))
                .cookie(parent)).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/v1/students/" + first + "/results").param("academicYearId", String.valueOf(year))
                .cookie(director)).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].publishedAt").doesNotExist());

        publish(director).andExpect(status().isOk());
        book(parent, first).andExpect(status().isOk())
                .andExpect(jsonPath("$.average").value(14.0))
                .andExpect(jsonPath("$.teacherComment").value("Works hard"))
                .andExpect(jsonPath("$.publishedAt").doesNotExist());
        book(otherParent, first).andExpect(status().isNotFound());
        book(otherParent, studentOf(students.get(1))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/students/" + first + "/results").param("academicYearId", String.valueOf(year))
                .cookie(parent)).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].resultType").value("PERIOD"))
                .andExpect(jsonPath("$[0].rank").value(2));
        mvc.perform(get("/api/v1/students/" + first + "/results").param("academicYearId", String.valueOf(year))
                .cookie(otherParent)).andExpect(status().isNotFound());

        // MN-06: after a class change the new class's result is newer but not published; the family still opens
        // the published one (the list shows it)
        long classC = createClass(school, "7C-moved");
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on, status) values (?, ?, ?, ?, "
                + "'COMPLETED')").param(first).param(classC).param(school).param(START).update();
        long moved = jdbc.sql("select id from enrollments where student_id = ? and class_id = ?").param(first)
                .param(classC).query(Long.class).single();
        jdbc.sql("""
                        insert into student_results (academic_year_id, school_id, class_id, enrollment_id, result_type,
                               assessment_period_id, semester_id, total_score, average, average_percent, class_rank,
                               class_size, calculated_at)
                        select academic_year_id, school_id, ?, ?, result_type, assessment_period_id, semester_id,
                               total_score, average, average_percent, 1, 1, calculated_at + interval '1' minute
                        from student_results where enrollment_id = ?""")
                .param(classC).param(moved).param(students.get(0)).update();
        book(parent, first).andExpect(status().isOk()).andExpect(jsonPath("$.className").value("7A"));
        jdbc.sql("delete from student_results where enrollment_id = ?").param(moved).update();
        jdbc.sql("delete from enrollments where id = ?").param(moved).update();

        // cached once published: a change in the database does not show ...
        jdbc.sql("update classes set name = '7A-renamed' where id = ?").param(classA).update();
        book(parent, first).andExpect(jsonPath("$.className").value("7A"));
        book(director, first).andExpect(jsonPath("$.className").value("7A"))
                .andExpect(jsonPath("$.publishedAt").exists());
        // ... until the result is calculated and published again
        calculate("/api/v1/classes/" + classA + "/results/calculate",
                "{" + DEC_BODY_TYPE + dec + ",\"confirmRepublish\":true}");
        book(parent, first).andExpect(jsonPath("$.code").value("RESULT_NOT_PUBLISHED"));
        publish(director).andExpect(status().isOk());
        book(parent, first).andExpect(status().isOk()).andExpect(jsonPath("$.className").value("7A-renamed"));
    }

    // S5-T08 (RA-4-06): a YEAR result needs a test in every semester
    @Test
    void yearResultsWaitForATestInEverySemester() throws Exception {
        String name = TestAccounts.unique("R").substring(0, 10);
        LocalDate start = START.plusYears(2);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .param(name).param(start).param(start.plusMonths(10).minusDays(1)).update();
        long other = jdbc.sql("select id from academic_years where name = ?").param(name).query(Long.class).single();
        jdbc.sql("insert into semesters (academic_year_id, number, start_date, end_date) values (?, 1, ?, ?), "
                + "(?, 2, ?, ?)").param(other).param(start).param(start.plusMonths(5).minusDays(1)).param(other)
                .param(start.plusMonths(5)).param(start.plusMonths(10).minusDays(1)).update();
        jdbc.sql("""
                        insert into assessment_periods (academic_year_id, semester_id, period_type, name_kh, name_en)
                        select ?, id, 'SEMESTER_EXAM', 'ប្រឡង', 'Exam' from semesters where academic_year_id = ? and number = 1""")
                .param(other).param(other).update();
        String body = "{\"resultType\":\"YEAR\",\"academicYearId\":" + other + "}";
        post(director, "/api/v1/schools/" + school + "/results/calculate", body).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("YEAR_NOT_READY"))
                .andExpect(jsonPath("$.detail").value("Year results need at least one test in every semester. "
                        + "No test yet in semester 2."));
        // this test's year has tests in both semesters: only the lock is missing
        post(director, "/api/v1/schools/" + school + "/results/calculate",
                "{\"resultType\":\"YEAR\",\"academicYearId\":" + year + "}")
                .andExpect(jsonPath("$.code").value("PERIOD_NOT_LOCKED"));
    }

    // ---------------------------------------------------------------------------------------------
    // S5-T07: parent and student self-service (API-PAR-01..05)
    // ---------------------------------------------------------------------------------------------

    private ResultActions me(Cookie who, String path) throws Exception {
        return mvc.perform(get("/api/v1/me" + path).header(HttpHeaders.ACCEPT_LANGUAGE, "en").cookie(who));
    }

    @Test
    void parentsSeeOnlyTheirOwnChildrenAndOnlyPublishedResults() throws Exception {
        long first = studentOf(students.get(0));
        long second = studentOf(students.get(1));
        Cookie parent = parentOf(students.get(0));
        Cookie otherParent = parentOf(students.get(1));
        absent(students.get(0), LocalDate.of(2093, 12, 5), "ABSENT_PERMISSION");
        absent(students.get(0), LocalDate.of(2093, 12, 8), "LATE");
        absent(students.get(0), LocalDate.of(2093, 11, 20), "ABSENT_NO_PERMISSION");
        lock(dec);
        calculate("/api/v1/classes/" + classA + "/results/calculate", "{" + DEC_BODY_TYPE + dec + "}");

        me(parent, "/children").andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("private")))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-cache")))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].studentId").value(String.valueOf(first)))
                .andExpect(jsonPath("$[0].placement.className").value("7A"))
                .andExpect(jsonPath("$[0].placement.academicYearId").value(String.valueOf(year)));
        // staff and other families: never someone else's child (404); staff have no children list
        me(director, "/children").andExpect(status().isForbidden());
        me(otherParent, "/children/" + first + "/summary").andExpect(status().isNotFound());
        me(otherParent, "/children/" + first + "/attendance").andExpect(status().isNotFound());
        me(director, "/children/" + first + "/summary").andExpect(status().isNotFound());
        me(parent, "/children/" + second + "/summary").andExpect(status().isNotFound());
        me(parent, "/student").andExpect(status().isForbidden());

        // nothing published yet: no latest result, no report book
        me(parent, "/children/" + first + "/summary").andExpect(status().isOk())
                .andExpect(jsonPath("$.child.nameKh").value("ក"))
                .andExpect(jsonPath("$.latestResult").doesNotExist())
                .andExpect(jsonPath("$.announcements", hasSize(0)));
        String bookUrl = "/children/" + first + "/report-book?academicYearId=" + year
                + "&resultType=PERIOD&assessmentPeriodId=" + dec;
        me(parent, bookUrl).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESULT_NOT_PUBLISHED"));
        me(parent, "/children/" + first + "/results").andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));

        // attendance by month: days with a record and totals
        me(parent, "/children/" + first + "/attendance?month=2093-12").andExpect(status().isOk())
                .andExpect(jsonPath("$.month").value("2093-12"))
                .andExpect(jsonPath("$.days[*].date", contains("2093-12-05", "2093-12-08")))
                .andExpect(jsonPath("$.totals.permission").value(1))
                .andExpect(jsonPath("$.totals.noPermission").value(0))
                .andExpect(jsonPath("$.totals.late").value(1));
        me(parent, "/children/" + first + "/attendance?month=2093-11")
                .andExpect(jsonPath("$.totals.noPermission").value(1));
        me(parent, "/children/" + first + "/attendance?month=December").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("month"));

        // the summary read above is cached for a minute; publishing drops it, so the parent sees the result at once
        publish(director).andExpect(status().isOk());
        me(parent, "/children/" + first + "/summary")
                .andExpect(jsonPath("$.latestResult.resultType").value("PERIOD"))
                .andExpect(jsonPath("$.latestResult.nameEn").value("December test"))
                .andExpect(jsonPath("$.latestResult.average").value(14.0))
                .andExpect(jsonPath("$.latestResult.rank").value(2));
        me(parent, bookUrl).andExpect(status().isOk()).andExpect(jsonPath("$.average").value(14.0))
                .andExpect(jsonPath("$.publishedAt").doesNotExist());
        me(otherParent, bookUrl).andExpect(status().isNotFound());
        // S5-T10: the report book list (default: the year of the child's class)
        me(parent, "/children/" + first + "/results").andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].resultType").value("PERIOD"))
                .andExpect(jsonPath("$[0].nameEn").value("December test"));
        me(parent, "/children/" + first + "/results?academicYearId=" + year).andExpect(jsonPath("$", hasSize(1)));
        me(otherParent, "/children/" + first + "/results").andExpect(status().isNotFound());

        // ETag: an unchanged answer is not sent again
        String etag = me(parent, "/children").andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(etag).isNotBlank();
        mvc.perform(get("/api/v1/me/children").header(HttpHeaders.IF_NONE_MATCH, etag).cookie(parent))
                .andExpect(status().isNotModified());

        // S5-T13 (security review F2): a withdrawn result leaves the home screen at once, not after the 60 s cache
        me(parent, "/children/" + first + "/summary").andExpect(jsonPath("$.latestResult.rank").value(2));
        calculate("/api/v1/classes/" + classA + "/results/calculate",
                "{" + DEC_BODY_TYPE + dec + ",\"confirmRepublish\":true}");
        me(parent, "/children/" + first + "/summary").andExpect(jsonPath("$.latestResult").doesNotExist());
    }

    @Test
    void aParentWhoIsAlsoStaffSeesOnlyPublishedResultsAsAParent() throws Exception {
        long first = studentOf(students.get(0));
        String u = TestAccounts.unique("rdirpar");
        long user = data.user(u, false, "SCHOOL_DIRECTOR", "SCHOOL", school);
        jdbc.sql("insert into user_roles (user_id, role_id, scope_type) select ?, id, 'SELF' from roles where code = "
                + "'PARENT'").param(user).update();
        String name = TestAccounts.unique("g");
        jdbc.sql("insert into guardians (name_kh, registered_school_id, user_id) values (?, ?, ?)").param(name)
                .param(school).param(user).update();
        jdbc.sql("insert into student_guardians (student_id, guardian_id, relationship, is_primary) select ?, id, "
                + "'FATHER', true from guardians where name_kh = ?").param(first).param(name).update();
        Cookie both = TestAccounts.cookies(mvc, u)[0];
        lock(dec);
        calculate("/api/v1/classes/" + classA + "/results/calculate", "{" + DEC_BODY_TYPE + dec + "}");

        // as staff the director sees the unpublished book; as a parent, not yet
        book(both, first).andExpect(status().isOk());
        me(both, "/children/" + first + "/report-book?academicYearId=" + year + "&resultType=PERIOD"
                + "&assessmentPeriodId=" + dec).andExpect(jsonPath("$.code").value("RESULT_NOT_PUBLISHED"));
        me(both, "/children").andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void aStudentSeesOnlyThemselves() throws Exception {
        long first = studentOf(students.get(0));
        String u = TestAccounts.unique("rstu");
        long user = data.user(u, false, "STUDENT", "SELF", null);
        jdbc.sql("update students set user_id = ? where id = ?").param(user).param(first).update();
        Cookie student = TestAccounts.cookies(mvc, u)[0];
        lock(dec);
        calculate("/api/v1/classes/" + classA + "/results/calculate", "{" + DEC_BODY_TYPE + dec + "}");

        me(student, "/student").andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.child.studentId").value(String.valueOf(first)))
                .andExpect(jsonPath("$.results", hasSize(0)));
        me(student, "/children").andExpect(status().isForbidden());
        me(student, "/children/" + studentOf(students.get(1)) + "/summary").andExpect(status().isNotFound());
        // staff endpoints stay closed
        ranking(student, "PERIOD", "assessmentPeriodId", dec).andExpect(status().isForbidden());
        book(student, studentOf(students.get(1))).andExpect(status().isNotFound());

        publish(director).andExpect(status().isOk());
        store.clear();
        me(student, "/student").andExpect(jsonPath("$.results", hasSize(1)))
                .andExpect(jsonPath("$.summary.latestResult.rank").value(2));
    }

    // ---------------------------------------------------------------------------------------------
    // S5-T06: report book PDFs (API-RES-08 class job, API-RES-09 one student made once and shared)
    // ---------------------------------------------------------------------------------------------

    private ResultActions studentPdf(Cookie who, long student) throws Exception {
        return mvc.perform(get("/api/v1/students/" + student + "/report-book/pdf")
                .param("academicYearId", String.valueOf(year)).param("resultType", "PERIOD")
                .param("assessmentPeriodId", String.valueOf(dec)).header(HttpHeaders.ACCEPT_LANGUAGE, "en").cookie(who));
    }

    private static String url(ResultActions done) throws Exception {
        return JsonPath.<String>read(done.andReturn().getResponse().getContentAsString(), "$.link.downloadUrl");
    }

    @Test
    void studentPdfIsMadeOnceAndSharedByStaffAndFamily() throws Exception {
        long first = studentOf(students.get(0));
        Cookie parent = parentOf(students.get(0));
        Cookie otherParent = parentOf(students.get(1));
        lock(dec);
        calculate("/api/v1/classes/" + classA + "/results/calculate", "{" + DEC_BODY_TYPE + dec + "}");
        // only published results get a stored PDF, for staff too
        studentPdf(director, first).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESULT_NOT_PUBLISHED"));
        publish(director).andExpect(status().isOk());

        int renders = FakePdfRenderer.RENDERS.get();
        String job = JsonPath.read(studentPdf(parent, first).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING")).andReturn().getResponse().getContentAsString(),
                "$.jobId");
        // asking again while it runs gives the same job
        studentPdf(parent, first).andExpect(status().isAccepted()).andExpect(jsonPath("$.jobId").value(job));
        worker.runPending();
        mvc.perform(get("/api/v1/jobs/" + job).cookie(parent)).andExpect(jsonPath("$.status").value("SUCCEEDED"));
        assertThat(FakePdfRenderer.LAST_HTML.get())
                .contains("Content-Security-Policy", "សៀវភៅតាមដានការសិក្សា", "ចំណាត់ថ្នាក់៖ ២ / ៤", "Subject A");

        // stored once: the parent and the director download the same file; no second render
        String parentLink = url(studentPdf(parent, first).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY")));
        String directorLink = url(studentPdf(director, first).andExpect(status().isOk()));
        assertThat(FakePdfRenderer.RENDERS.get()).isEqualTo(renders + 1);
        byte[] pdf = mvc.perform(get(parentLink).cookie(parent)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsByteArray();
        assertThat(new String(pdf, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF-fake pages=1");
        mvc.perform(get(directorLink).cookie(director)).andExpect(status().isOk());
        // a link is for its user only; another family neither gets a link nor uses the parent's
        mvc.perform(get(parentLink).cookie(otherParent)).andExpect(status().isNotFound());
        studentPdf(otherParent, first).andExpect(status().isNotFound());
        studentPdf(otherDirector, first).andExpect(status().isNotFound());
        assertThat(jdbc.sql("select count(*) from report_book_files where enrollment_id = ?").param(students.get(0))
                .query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void classPdfIsOneJobForStaffOnly() throws Exception {
        String body = "{" + DEC_BODY_TYPE + dec + "}";
        String url = "/api/v1/classes/" + classA + "/report-books/pdf";
        post(director, url, body).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESULTS_NOT_CALCULATED"));
        lock(dec);
        calculate("/api/v1/classes/" + classA + "/results/calculate", body);
        post(otherDirector, url, body).andExpect(status().isNotFound());
        post(parentOf(students.get(0)), url, body).andExpect(status().isNotFound());
        // before publishing too: the director prints the class to check and sign
        String job = JsonPath.read(post(director, url, body).andExpect(status().isAccepted()).andReturn()
                .getResponse().getContentAsString(), "$.jobId");
        worker.runPending();
        String view = mvc.perform(get("/api/v1/jobs/" + job).cookie(director)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.result.students").value(4))
                .andReturn().getResponse().getContentAsString();
        String fileId = JsonPath.read(view, "$.resultFileId");
        String link = JsonPath.read(mvc.perform(get("/api/v1/files/" + fileId).cookie(director))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.downloadUrl");
        assertThat(new String(mvc.perform(get(link).cookie(director)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.US_ASCII))
                .isEqualTo("%PDF-fake pages=4");
        // class-list order (by Khmer name): ក, ខ, គ, ឃ
        String html = FakePdfRenderer.LAST_HTML.get();
        assertThat(html.indexOf("ឈ្មោះសិស្ស៖ ក<")).isLessThan(html.indexOf("ឈ្មោះសិស្ស៖ ខ<"));
        assertThat(html.indexOf("ឈ្មោះសិស្ស៖ គ<")).isLessThan(html.indexOf("ឈ្មោះសិស្ស៖ ឃ<"));
    }

    // ---------------------------------------------------------------------------------------------
    // S6-T07: "results ready" (FR-PAR-005) and the bot's /results and /attendance (FR-PAR-004)
    // ---------------------------------------------------------------------------------------------

    private long nextUpdate = System.nanoTime();

    /** A parent login (English) guardian of the given enrollments, linked to the chat when not null. */
    private long familyUser(Long chat, long... enrollments) {
        String p = TestAccounts.unique("tgpar");
        long user = data.user(p, false, "PARENT", "SELF", null);
        jdbc.sql("update users set telegram_chat_id = ?, preferred_language = 'en' where id = ?").param(chat)
                .param(user).update();
        jdbc.sql("insert into guardians (name_kh, registered_school_id, user_id) values (?, ?, ?)").param(p)
                .param(school).param(user).update();
        for (long enrollment : enrollments) {
            jdbc.sql("insert into student_guardians (student_id, guardian_id, relationship) select e.student_id, "
                    + "g.id, 'MOTHER' from enrollments e, guardians g where e.id = ? and g.user_id = ?")
                    .param(enrollment).param(user).update();
        }
        return user;
    }

    private long newChat() {
        // other tests leave messages in the shared outbox: they would use up the per-bot rate here
        jdbc.sql("update notifications set status = 'CANCELLED' where status = 'PENDING'").update();
        store.clear();
        return 500_000_000_000L + (System.nanoTime() % 1_000_000_000L) * 7;
    }

    /** Runs the sender until the 1 ms per-chat gap has let every due message out. */
    private void drain() throws InterruptedException {
        for (int i = 0; i < 5; i++) {
            sender.runPending();
            Thread.sleep(5);
        }
    }

    private List<String> sentTo(long chat) {
        return telegram.sent().stream().filter(m -> m.chatId() == chat).map(SentMessage::text).toList();
    }

    /** A chat sends text to the bot; the update job and the sender run; returns what that chat received. */
    private List<String> ask(long chat, String text) throws Exception {
        telegram.reset();
        String json = "{\"update_id\":" + (++nextUpdate) + ",\"message\":{\"message_id\":1,\"chat\":{\"id\":" + chat
                + ",\"type\":\"private\"},\"text\":\"" + text + "\"}}";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/integrations/telegram/webhook/1").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Telegram-Bot-Api-Secret-Token", "test-webhook-secret").content(json))
                .andExpect(status().isOk());
        worker.runPending();
        drain();
        return sentTo(chat);
    }

    private long inApp(long user) {
        return jdbc.sql("select count(*) from notifications where user_id = ? and channel = 'IN_APP' "
                + "and kind = 'RESULTS_READY'").param(user).query(Long.class).single();
    }

    @Test
    void publishingTellsFamiliesAndRepublishingSaysCorrected() throws Exception {
        telegram.reset();
        long chat = newChat();
        long linked = familyUser(chat, students.get(0));
        long unlinked = familyUser(null, students.get(1));
        long first = studentOf(students.get(0));
        lock(dec);
        calculate("/api/v1/classes/" + classA + "/results/calculate", "{" + DEC_BODY_TYPE + dec + "}");
        assertThat(inApp(linked)).isZero();

        publish(director).andExpect(status().isOk());
        worker.runPending();
        drain();
        // Telegram only to the linked parent, with the report book link; in-app for both
        assertThat(sentTo(chat)).hasSize(1);
        assertThat(sentTo(chat).get(0)).startsWith("Results of ក are ready: December test (class 7A).")
                .contains("/family/" + first + "/report-book?year=" + year + "&type=PERIOD&period=" + dec);
        assertThat(inApp(linked)).isEqualTo(1);
        assertThat(inApp(unlinked)).isEqualTo(1);

        // publishing again without a change sends nothing
        publish(director).andExpect(status().isOk());
        worker.runPending();
        drain();
        assertThat(sentTo(chat)).hasSize(1);

        // recalculated and published again: "corrected"
        calculate("/api/v1/classes/" + classA + "/results/calculate",
                "{" + DEC_BODY_TYPE + dec + ",\"confirmRepublish\":true}");
        publish(director).andExpect(status().isOk()).andExpect(jsonPath("$.publishCount").value(2));
        worker.runPending();
        drain();
        assertThat(sentTo(chat)).hasSize(2);
        assertThat(sentTo(chat).get(1)).startsWith("Corrected results of ក: December test");
        assertThat(inApp(linked)).isEqualTo(2);
    }

    @Test
    void withdrawingResultsStopsTheirUnsentMessages() throws Exception {
        telegram.reset();
        long chat = newChat();
        familyUser(chat, students.get(0));
        lock(dec);
        calculate("/api/v1/classes/" + classA + "/results/calculate", "{" + DEC_BODY_TYPE + dec + "}");
        publish(director).andExpect(status().isOk());
        worker.runPending();                       // "results ready" is queued for the parent's chat, not sent yet
        assertThat(jdbc.sql("select count(*) from notifications where chat_id = ? and status = 'PENDING'")
                .param(chat).query(Long.class).single()).isEqualTo(1);

        // the director recalculates: the results are withdrawn, so the old message must not go out (review M2)
        calculate("/api/v1/classes/" + classA + "/results/calculate",
                "{" + DEC_BODY_TYPE + dec + ",\"confirmRepublish\":true}");

        assertThat(jdbc.sql("select status from notifications where chat_id = ?").param(chat).query(String.class)
                .list()).containsExactly("CANCELLED");
        drain();
        assertThat(sentTo(chat)).isEmpty();
    }

    @Test
    void theBotAnswersOnlyTheLinkedParentsOwnChildrenAndOnlyPublishedResults() throws Exception {
        long chat = newChat();
        familyUser(chat, students.get(0), students.get(2));
        long otherChat = chat + 1;
        familyUser(otherChat, students.get(1));
        lock(dec);
        calculate("/api/v1/classes/" + classA + "/results/calculate", "{" + DEC_BODY_TYPE + dec + "}");

        // calculated but not published: nothing to tell
        assertThat(ask(chat, "/results")).containsExactlyInAnyOrder(
                "ក: no results have been published yet.", "គ: no results have been published yet.");

        publish(director).andExpect(status().isOk());
        worker.runPending();
        drain();         // the "results ready" messages go out first
        store.clear();   // the family summary is cached for a minute
        // one answer per child; s1 14.00 rank 2, s3 17.00 rank 1; never the other family's child (ខ)
        List<String> answers = ask(chat, "/results");
        assertThat(answers).hasSize(2);
        assertThat(answers).anySatisfy(a -> assertThat(a).startsWith("ក, December test: average 14")
                .contains("rank 2 of 4"));
        assertThat(answers).anySatisfy(a -> assertThat(a).startsWith("គ, December test: average 17")
                .contains("rank 1 of 4"));
        assertThat(answers).noneMatch(a -> a.contains("ខ"));
        assertThat(ask(otherChat, "/results")).singleElement().asString().startsWith("ខ, December test");

        assertThat(ask(chat, "/attendance")).hasSize(2)
                .allSatisfy(a -> assertThat(a).contains("absent with permission"));

        // an unlinked chat must link first; a linked teacher is not a parent
        assertThat(ask(chat + 2, "/results")).singleElement().asString().contains("មិនទាន់ភ្ជាប់");   // unknown chat: Khmer
        String t = TestAccounts.unique("tgteach");
        long teacherUser = data.user(t, false, "TEACHER", "SCHOOL", school);
        jdbc.sql("update users set telegram_chat_id = ?, preferred_language = 'en' where id = ?")
                .param(chat + 3).param(teacherUser).update();
        assertThat(ask(chat + 3, "/attendance")).containsExactly("This question is for parents. Please use the school app.");
    }
}
