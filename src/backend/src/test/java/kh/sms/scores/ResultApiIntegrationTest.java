package kh.sms.scores;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import kh.sms.jobs.JobWorker;
import kh.sms.shared.redis.InMemoryFastStore;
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
// req: FR-RES-001, FR-RES-003, BR-034..037, API-RES-01..03, S4-T05
@SpringBootTest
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
        jdbc.sql("insert into curriculum_subjects (academic_year_id, grade_id, subject_id, max_score, coefficient) "
                + "values (?, 7, ?, 20, 2), (?, 7, ?, 20, 1)").param(year).param(subjectA).param(year).param(subjectB)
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
        worker.runPending();   // the first one finishes and frees the school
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
}
