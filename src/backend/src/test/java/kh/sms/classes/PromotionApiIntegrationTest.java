package kh.sms.classes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
 * 학년말 진급 통합 테스트.
 * Year-end promotion (API-CLS-09): the preview follows the YEAR result (pass at 50 %), staff changes, every student
 * needs a result, target classes of the right year and grade, graduation at the last grade of the level, the job
 * keeps the old enrollment (COMPLETED) and creates next year's, a second run changes nothing, past years refused.
 *
 * <pre>
 * 7A (grade 7): ក 70 % → PROMOTED (→ 8A), ខ 40 % → REPEAT (→ 7A next year), គ no YEAR result (staff choose),
 *               ឃ transferred out (not promoted)
 * 9A (grade 9, last of lower secondary): ង 60 % → GRADUATED, ច 30 % → REPEAT (→ 9A next year)
 * </pre>
 */
// req: FR-CLS-005, BR-006, BR-007, API-CLS-09, S5-T08
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PromotionApiIntegrationTest {

    private static final LocalDate START = LocalDate.of(2097, 11, 1);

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

    private long school;
    private long year;
    private long nextYear;
    private long class7;
    private long class9;
    private long next8;
    private long next7;
    private long next9;
    private long other8;
    private Cookie director;
    private Cookie teacher;
    private Cookie otherDirector;
    private long[] e7;
    private long[] e9;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        TestAccounts data = new TestAccounts(jdbc, passwords);
        long district = data.district();
        school = data.school(district);
        long otherSchool = data.school(district);
        year = year(START);
        nextYear = year(START.plusYears(1));
        jdbc.sql("update academic_years set is_current = false where is_current").update();
        jdbc.sql("update academic_years set is_current = true where id = ?").param(year).update();
        class7 = createClass(school, year, 7, "7A");
        class9 = createClass(school, year, 9, "9A");
        next8 = createClass(school, nextYear, 8, "8A");
        next7 = createClass(school, nextYear, 7, "7A");
        next9 = createClass(school, nextYear, 9, "9A");
        other8 = createClass(otherSchool, nextYear, 8, "8A");
        e7 = new long[] {enroll(class7, "ក", "70"), enroll(class7, "ខ", "40"), enroll(class7, "គ", null),
            enroll(class7, "ឃ", "90")};
        jdbc.sql("update enrollments set status = 'TRANSFERRED_OUT', left_on = ? where id = ?")
                .param(START.plusMonths(3)).param(e7[3]).update();
        e9 = new long[] {enroll(class9, "ង", "60"), enroll(class9, "ច", "30")};

        String d = TestAccounts.unique("pdir");
        data.user(d, false, "SCHOOL_DIRECTOR", "SCHOOL", school);
        director = TestAccounts.cookies(mvc, d)[0];
        String t = TestAccounts.unique("pteach");
        data.user(t, false, "TEACHER", "SCHOOL", school);
        teacher = TestAccounts.cookies(mvc, t)[0];
        String od = TestAccounts.unique("podir");
        data.user(od, false, "SCHOOL_DIRECTOR", "SCHOOL", otherSchool);
        otherDirector = TestAccounts.cookies(mvc, od)[0];
    }

    private long year(LocalDate start) {
        String name = TestAccounts.unique("P").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)").param(name).param(start)
                .param(start.plusMonths(10).minusDays(1)).update();
        return jdbc.sql("select id from academic_years where name = ?").param(name).query(Long.class).single();
    }

    private long createClass(long schoolId, long yearId, int grade, String name) {
        jdbc.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, ?, ?)")
                .param(schoolId).param(yearId).param(grade).param(name).update();
        return jdbc.sql("select id from classes where school_id = ? and academic_year_id = ? and name = ?")
                .param(schoolId).param(yearId).param(name).query(Long.class).single();
    }

    /** Enrolls a new student and stores their YEAR result (percent of the maximum, or none). */
    private long enroll(long classId, String nameKh, String percent) {
        String code = TestAccounts.unique("TMP-PR");
        jdbc.sql("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values (?, ?, ?, 'F', "
                + "date '2084-01-01')").param(code).param(school).param(nameKh).update();
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) select id, ?, ?, ? from students "
                + "where student_code = ?").param(classId).param(school).param(START).param(code).update();
        long id = jdbc.sql("select e.id from enrollments e join students s on s.id = e.student_id where "
                + "s.student_code = ?").param(code).query(Long.class).single();
        if (percent != null) {
            BigDecimal p = new BigDecimal(percent);
            jdbc.sql("""
                            insert into student_results (academic_year_id, school_id, class_id, enrollment_id, result_type,
                                                         total_score, average, average_percent, class_rank, class_size)
                            values (?, ?, ?, ?, 'YEAR', ?, ?, ?, 1, 1)""")
                    .param(year).param(school).param(classId).param(id).param(p).param(p.divide(BigDecimal.valueOf(5)))
                    .param(p).update();
        }
        return id;
    }

    private ResultActions promote(Cookie who, boolean dryRun, String classes) throws Exception {
        return promote(who, dryRun, year, nextYear, classes);
    }

    private ResultActions promote(Cookie who, boolean dryRun, long from, long to, String classes) throws Exception {
        return mvc.perform(post("/api/v1/schools/" + school + "/promotion").param("dryRun", String.valueOf(dryRun))
                .with(csrf()).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"academicYearId\":" + from + ",\"nextAcademicYearId\":" + to + ",\"classes\":[" + classes
                        + "]}"));
    }

    private String plan7(String changes) {
        return "{\"classId\":" + class7 + ",\"promotedToClassId\":" + next8 + ",\"repeatToClassId\":" + next7
                + ",\"changes\":[" + changes + "]}";
    }

    private String plan9() {
        return "{\"classId\":" + class9 + ",\"repeatToClassId\":" + next9 + "}";
    }

    private String change(long enrollment, String result) {
        return "{\"enrollmentId\":" + enrollment + ",\"yearResult\":\"" + result + "\"}";
    }

    private Map<String, Object> run(ResultActions confirmed) throws Exception {
        String jobId = JsonPath.read(confirmed.andExpect(status().isAccepted()).andReturn().getResponse()
                .getContentAsString(), "$.jobId");
        worker.runPending();
        String job = mvc.perform(get("/api/v1/jobs/" + jobId).cookie(director)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat((String) JsonPath.read(job, "$.status")).isEqualTo("SUCCEEDED");
        return JsonPath.read(job, "$.result");
    }

    @Test
    void previewFollowsTheYearResultAndEveryStudentNeedsOne() throws Exception {
        promote(director, true, plan7("") + "," + plan9()).andExpect(status().isOk())
                .andExpect(jsonPath("$.passPercent").value(50))
                .andExpect(jsonPath("$.missing").value(1))
                .andExpect(jsonPath("$.classes[0].students[*].nameKh", contains("ក", "ខ", "គ")))
                .andExpect(jsonPath("$.classes[0].students[*].suggested", contains("PROMOTED", "REPEAT", null)))
                .andExpect(jsonPath("$.classes[0].promoted").value(1))
                .andExpect(jsonPath("$.classes[0].repeat").value(1))
                .andExpect(jsonPath("$.classes[0].missing").value(1))
                .andExpect(jsonPath("$.classes[1].students[*].result", contains("GRADUATED", "REPEAT")))
                .andExpect(jsonPath("$.classes[1].graduated").value(1));
        // every student needs a result before confirming
        promote(director, false, plan7("") + "," + plan9()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROMOTION_INCOMPLETE"))
                .andExpect(jsonPath("$.detail").value("1 students have no year result yet. Calculate the year "
                        + "results or choose a result for each student."));
        // a staff decision replaces the suggestion
        promote(director, true, plan7(change(e7[2], "REPEAT") + "," + change(e7[1], "PROMOTED")))
                .andExpect(jsonPath("$.missing").value(0))
                .andExpect(jsonPath("$.classes[0].students[*].result", contains("PROMOTED", "PROMOTED", "REPEAT")))
                .andExpect(jsonPath("$.classes[0].students[1].suggested").value("REPEAT"));

        // the plan is checked: graduation only at the last grade, target classes of next year and the right grade
        promote(director, true, plan7(change(e7[0], "GRADUATED"))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("classes[0].changes[0].yearResult"));
        promote(director, true, plan7(change(e9[0], "REPEAT"))).andExpect(status().isUnprocessableContent());
        promote(director, true, "{\"classId\":" + class7 + ",\"promotedToClassId\":" + next7 + "}")
                .andExpect(jsonPath("$.errors[0].field").value("classes[0].promotedToClassId"));
        promote(director, true, "{\"classId\":" + class7 + ",\"promotedToClassId\":" + other8 + "}")
                .andExpect(jsonPath("$.errors[0].field").value("classes[0].promotedToClassId"));
        promote(director, true, "{\"classId\":" + class7 + ",\"repeatToClassId\":" + class7 + "}")
                .andExpect(jsonPath("$.errors[0].field").value("classes[0].repeatToClassId"));
        promote(director, false, "{\"classId\":" + class9 + "}")
                .andExpect(jsonPath("$.errors[0].field").value("classes[0].repeatToClassId"))
                .andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));
        promote(director, true, "{\"classId\":" + next8 + "}")
                .andExpect(jsonPath("$.errors[0].field").value("classes[0].classId"));
        promote(director, true, "").andExpect(status().isUnprocessableContent());

        // only the school's class managers
        promote(teacher, true, plan9()).andExpect(status().isForbidden());
        promote(otherDirector, true, plan9()).andExpect(status().isNotFound());
    }

    @Test
    void theJobKeepsTheOldYearAndCreatesNextYearsEnrollmentsOnce() throws Exception {
        Map<String, Object> result = run(promote(director, false, plan7(change(e7[2], "REPEAT")) + "," + plan9()));
        assertThat(result).containsEntry("classes", 2).containsEntry("promoted", 1).containsEntry("repeat", 3)
                .containsEntry("graduated", 1).containsEntry("alreadyDone", 0);

        // the old enrollments are kept, closed with the result (BR-006)
        assertThat(jdbc.sql("select year_result from enrollments where id in (?, ?, ?, ?, ?) order by id")
                .param(e7[0]).param(e7[1]).param(e7[2]).param(e9[0]).param(e9[1]).query(String.class).list())
                .containsExactly("PROMOTED", "REPEAT", "REPEAT", "GRADUATED", "REPEAT");
        assertThat(jdbc.sql("select count(*) from enrollments where id in (?, ?, ?) and status = 'COMPLETED' and "
                + "year_result_by is not null and year_result_at is not null").param(e7[0]).param(e7[1]).param(e7[2])
                .query(Long.class).single()).isEqualTo(3);
        assertThat(jdbc.sql("select status from enrollments where id = ?").param(e7[3]).query(String.class).single())
                .isEqualTo("TRANSFERRED_OUT");
        // next year: promoted → 8A, repeaters → same grade with the flag, graduate → none
        assertThat(nextYearClassOf(e7[0])).isEqualTo(List.of(next8 + ":false"));
        assertThat(nextYearClassOf(e7[1])).isEqualTo(List.of(next7 + ":true"));
        assertThat(nextYearClassOf(e7[2])).isEqualTo(List.of(next7 + ":true"));
        assertThat(nextYearClassOf(e9[0])).isEmpty();
        assertThat(nextYearClassOf(e9[1])).isEqualTo(List.of(next9 + ":true"));
        assertThat(jdbc.sql("select enrolled_on from enrollments where class_id = ? fetch first 1 rows only")
                .param(next8).query(LocalDate.class).single()).isEqualTo(START.plusYears(1));
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'enrollments' and school_id = ? and "
                + "action = 'UPDATE' and record_id is null").param(school).query(Long.class).single()).isEqualTo(2);

        // running it again (even with another decision) changes nothing: decided students keep their result
        Map<String, Object> again = run(promote(director, false, plan7(change(e7[2], "PROMOTED")) + "," + plan9()));
        assertThat(again).containsEntry("promoted", 0).containsEntry("repeat", 0).containsEntry("graduated", 0)
                .containsEntry("alreadyDone", 5);
        assertThat(jdbc.sql("select count(*) from enrollments e join classes c on c.id = e.class_id where "
                + "c.academic_year_id = ?").param(nextYear).query(Long.class).single()).isEqualTo(4);
        promote(director, true, plan7("") + "," + plan9())
                .andExpect(jsonPath("$.missing").value(0))
                .andExpect(jsonPath("$.classes[0].students[*].done", contains(true, true, true)))
                .andExpect(jsonPath("$.classes[0].students[2].result").value("REPEAT"));

        // S5-T13 (review H2): the family keeps this year's class (and its results) while this year is current,
        // although the promoted child already has an ACTIVE place in next year's 8A
        TestAccounts data = new TestAccounts(jdbc, passwords);
        String p = TestAccounts.unique("ppar");
        long user = data.user(p, false, "PARENT", "SELF", null);
        String g = TestAccounts.unique("g");
        jdbc.sql("insert into guardians (name_kh, registered_school_id, user_id) values (?, ?, ?)").param(g).param(school)
                .param(user).update();
        jdbc.sql("insert into student_guardians (student_id, guardian_id, relationship) select e.student_id, g.id, "
                + "'MOTHER' from enrollments e, guardians g where e.id = ? and g.name_kh = ?").param(e7[0]).param(g)
                .update();
        mvc.perform(get("/api/v1/me/children").cookie(TestAccounts.cookies(mvc, p)[0])).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].placement.className").value("7A"))
                .andExpect(jsonPath("$[0].placement.academicYearId").value(String.valueOf(year)))
                .andExpect(jsonPath("$[0].placement.status").value("COMPLETED"));
    }

    private List<String> nextYearClassOf(long enrollment) {
        return jdbc.sql("""
                        select n.class_id, n.is_repeater from enrollments n join classes c on c.id = n.class_id
                        where c.academic_year_id = ? and n.student_id = (select student_id from enrollments where id = ?)""")
                .param(nextYear).param(enrollment).query((rs, i) -> rs.getLong(1) + ":" + rs.getBoolean(2)).list();
    }

    @Test
    void theNextYearMustExistAndPastYearsAreNeverChanged() throws Exception {
        long earlier = year(START.minusYears(1));
        promote(director, true, nextYear, year, plan9()).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("NEXT_YEAR_MISSING"));
        promote(director, true, year, earlier, plan9()).andExpect(jsonPath("$.code").value("NEXT_YEAR_MISSING"));
        promote(director, true, year, 999999999L, plan9()).andExpect(jsonPath("$.code").value("NEXT_YEAR_MISSING"));
        // once the next year is current, the year just ended can still be promoted ...
        jdbc.sql("update academic_years set is_current = false where is_current").update();
        jdbc.sql("update academic_years set is_current = true where id = ?").param(nextYear).update();
        promote(director, true, plan9()).andExpect(status().isOk());
        // ... but not a year further back
        long later = year(START.plusYears(2));
        jdbc.sql("update academic_years set is_current = false where is_current").update();
        jdbc.sql("update academic_years set is_current = true where id = ?").param(later).update();
        promote(director, true, plan9()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("YEAR_CLOSED"));
    }
}
