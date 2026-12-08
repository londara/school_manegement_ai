package kh.sms.scores;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.time.LocalDate;
import java.util.List;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 성적 API 통합 테스트: 성적표, 모든 규칙, 정정 감사, 담당 과목, 학교별 잠금, 완료 현황.
 * Score API: the sheet, every rule (range, decimals, absent, curriculum, year, assignment, students of the class),
 * audited corrections, the per-school lock and unlock, the period list per school, the completion overview and a
 * student's scores. Fixed dates in a far-away year, so the test never depends on today.
 */
// req: FR-SCO-001..005, BR-031..034, AMB-002, API-SCO-01..04, API-CAL-06/07, S4-T03, S4-T04
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ScoreApiIntegrationTest {

    private static final LocalDate START = LocalDate.of(2091, 11, 1);

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private InMemoryFastStore store;

    private TestAccounts data;
    private long school;
    private long otherSchool;
    private long year;
    private long period;
    private long otherYearPeriod;
    private long maths;
    private long pe;
    private long classA;
    private long classB;
    private long classOther;
    private List<Long> enrollmentsA;
    private long enrollmentB;
    private long leaver;
    private long studentA0;
    private Cookie director;
    private Cookie homeroom;
    private Cookie mathsTeacherB;
    private Cookie otherTeacher;
    private Cookie otherDirector;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        data = new TestAccounts(jdbc, passwords);
        long district = data.district();
        school = data.school(district);
        otherSchool = data.school(district);
        year = newYear(START);
        period = newPeriod(year, START);
        otherYearPeriod = newPeriod(newYear(START.plusYears(1)), START.plusYears(1));
        maths = subject("Mathematics", "គណិតវិទ្យា");
        pe = subject("Physical education", "អប់រំកាយ");
        jdbc.sql("""
                        insert into curriculum_subjects (academic_year_id, grade_id, subject_id, max_score, coefficient)
                        values (?, 7, ?, 50, 2)""").param(year).param(maths).update();

        classA = createClass(school, "7A");
        classB = createClass(school, "7B");
        classOther = createClass(otherSchool, "7A");
        enrollmentsA = List.of(enroll(classA, "ដារា", START, null), enroll(classA, "សុខា", START, null),
                enroll(classA, "វណ្ណា", START, null));
        studentA0 = jdbc.sql("select student_id from enrollments where id = ?").param(enrollmentsA.get(0))
                .query(Long.class).single();
        leaver = enroll(classA, "លាឈប់", START, LocalDate.of(2091, 12, 10));   // left before the test month ended
        enroll(classA, "ថ្មី", LocalDate.of(2092, 1, 5), null);                 // came after it
        enrollmentB = enroll(classB, "បុប្ផា", START, null);
        enroll(classOther, "សិស្សសាលាផ្សេង", START, null);

        String d = TestAccounts.unique("dir");
        data.user(d, false, "SCHOOL_DIRECTOR", "SCHOOL", school);
        director = TestAccounts.cookies(mvc, d)[0];
        String h = TestAccounts.unique("home");
        long homeroomUser = data.user(h, false, "TEACHER", "SCHOOL", school);
        homeroom = TestAccounts.cookies(mvc, h)[0];
        jdbc.sql("update classes set homeroom_staff_id = ? where id = ?").param(staffFor(homeroomUser, school))
                .param(classA).update();
        String m = TestAccounts.unique("maths");
        long mathsUser = data.user(m, false, "TEACHER", "SCHOOL", school);
        mathsTeacherB = TestAccounts.cookies(mvc, m)[0];
        jdbc.sql("insert into teaching_assignments (class_id, school_id, subject_id, staff_id) values (?, ?, ?, ?)")
                .param(classB).param(school).param(maths).param(staffFor(mathsUser, school)).update();
        String o = TestAccounts.unique("other");
        long otherUser = data.user(o, false, "TEACHER", "SCHOOL", school);
        otherTeacher = TestAccounts.cookies(mvc, o)[0];
        staffFor(otherUser, school);   // works at the school, teaches nothing
        String od = TestAccounts.unique("odir");
        data.user(od, false, "SCHOOL_DIRECTOR", "SCHOOL", otherSchool);
        otherDirector = TestAccounts.cookies(mvc, od)[0];
    }

    private long newYear(LocalDate start) {
        String name = TestAccounts.unique("S").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .param(name).param(start).param(start.plusMonths(10).minusDays(1)).update();
        return jdbc.sql("select id from academic_years where name = ?").param(name).query(Long.class).single();
    }

    /** Semester 1 (November to March) with its December test. */
    private long newPeriod(long yearId, LocalDate start) {
        jdbc.sql("insert into semesters (academic_year_id, number, start_date, end_date) values (?, 1, ?, ?)")
                .param(yearId).param(start).param(start.plusMonths(5).minusDays(1)).update();
        jdbc.sql("""
                        insert into assessment_periods (academic_year_id, semester_id, period_type, period_month, name_kh,
                                                        name_en)
                        select ?, id, 'MONTHLY_TEST', 12, 'ប្រឡងខែធ្នូ', 'December test' from semesters
                        where academic_year_id = ?""").param(yearId).param(yearId).update();
        return jdbc.sql("select id from assessment_periods where academic_year_id = ?").param(yearId)
                .query(Long.class).single();
    }

    private long subject(String en, String kh) {
        String code = TestAccounts.unique("SUB");
        jdbc.sql("insert into subjects (code, name_kh, name_en) values (?, ?, ?)").param(code).param(kh).param(en)
                .update();
        return jdbc.sql("select id from subjects where code = ?").param(code).query(Long.class).single();
    }

    private long createClass(long schoolId, String name) {
        jdbc.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 7, ?)")
                .param(schoolId).param(year).param(name).update();
        return jdbc.sql("select id from classes where school_id = ? and academic_year_id = ? and name = ?")
                .param(schoolId).param(year).param(name).query(Long.class).single();
    }

    private long enroll(long classId, String nameKh, LocalDate from, LocalDate leftOn) {
        String code = TestAccounts.unique("TMP-SC");
        long schoolId = jdbc.sql("select school_id from classes where id = ?").param(classId).query(Long.class).single();
        jdbc.sql("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values (?, ?, ?, 'F', "
                + "date '2079-01-01')").param(code).param(schoolId).param(nameKh).update();
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on, left_on, status) "
                        + "select id, ?, ?, ?, ?, ? from students where student_code = ?")
                .param(classId).param(schoolId).param(from).param(leftOn).param(leftOn == null ? "ACTIVE" : "TRANSFERRED_OUT")
                .param(code).update();
        return jdbc.sql("select e.id from enrollments e join students s on s.id = e.student_id where s.student_code = ?")
                .param(code).query(Long.class).single();
    }

    private long staffFor(long userId, long schoolId) {
        String code = TestAccounts.unique("ST");
        jdbc.sql("insert into staff (registered_school_id, staff_code, name_kh, user_id) values (?, ?, 'គ្រូ', ?)")
                .param(schoolId).param(code).param(userId).update();
        long id = jdbc.sql("select id from staff where staff_code = ?").param(code).query(Long.class).single();
        jdbc.sql("insert into school_staff (school_id, staff_id, position, start_date) values (?, ?, 'TEACHER', ?)")
                .param(schoolId).param(id).param(START.minusYears(1)).update();
        return id;
    }

    private String url(long classId) {
        return "/api/v1/classes/" + classId + "/scores";
    }

    private ResultActions sheet(Cookie who, long classId, long periodId, long subjectId) throws Exception {
        return mvc.perform(get(url(classId)).param("assessmentPeriodId", String.valueOf(periodId))
                .param("subjectId", String.valueOf(subjectId)).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en"));
    }

    private ResultActions save(Cookie who, long classId, long periodId, long subjectId, String body) throws Exception {
        return mvc.perform(json(put(url(classId)).param("assessmentPeriodId", String.valueOf(periodId))
                .param("subjectId", String.valueOf(subjectId)), who, body));
    }

    private ResultActions save(Cookie who, String body) throws Exception {
        return save(who, classA, period, maths, body);
    }

    private ResultActions lock(Cookie who, long schoolId, String action, String body) throws Exception {
        return mvc.perform(json(post("/api/v1/schools/" + schoolId + "/assessment-periods/" + period + "/" + action),
                who, body));
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Cookie who, String body) {
        return request.with(csrf()).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** Rows for the three students of 7A; each value is a score, "A" for absent, or null to leave the student out. */
    private String rows(String... values) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            if (values[i] == null) {
                continue;
            }
            if (sb.length() > 1) {
                sb.append(',');
            }
            sb.append("{\"enrollmentId\":").append(enrollmentsA.get(i)).append(',')
                    .append("A".equals(values[i]) ? "\"isAbsent\":true" : "\"score\":" + values[i]).append('}');
        }
        return sb.append(']').toString();
    }

    private long audits(String table, String action) {
        return jdbc.sql("select count(*) from audit_logs where table_name = ? and action = ? and school_id = ?")
                .param(table).param(action).param(school).query(Long.class).single();
    }

    @Test
    void homeroomTeacherEntersAndCorrectsScores() throws Exception {
        sheet(homeroom, classA, period, maths)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxScore").value(50))
                .andExpect(jsonPath("$.decimals").value(2))
                .andExpect(jsonPath("$.locked").value(false))
                .andExpect(jsonPath("$.editable").value(true))
                .andExpect(jsonPath("$.version").doesNotExist())
                .andExpect(jsonPath("$.subjectNameEn").value("Mathematics"))
                // only students in the class at the end of the test month: not the leaver, not the newcomer
                .andExpect(jsonPath("$.students", hasSize(3)))
                .andExpect(jsonPath("$.students[0].score").doesNotExist())
                .andExpect(jsonPath("$.students[0].isAbsent").value(false));

        save(homeroom, "{\"scores\":" + rows("42.5", "A", "50") + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.entered").value(2))
                .andExpect(jsonPath("$.absent").value(1))
                .andExpect(jsonPath("$.enteredAt").exists());
        assertThat(audits("score_sheets", "UPDATE")).isZero();   // the first entry is not a correction

        // a second save must carry the version it read
        save(homeroom, "{\"scores\":" + rows("42.5", "A", "50") + "}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        save(homeroom, "{\"version\":5,\"scores\":" + rows("42.5", "A", "50") + "}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        // correction: student 0 changes, student 2 is left out (loses the score)
        save(homeroom, "{\"version\":0,\"scores\":" + rows("43.25", "A", null) + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.entered").value(1))
                .andExpect(jsonPath("$.updatedAt").exists());
        assertThat(audits("score_sheets", "UPDATE")).isEqualTo(1);
        String newData = jdbc.sql("select cast(new_data as varchar(4000)) from audit_logs where table_name = "
                + "'score_sheets' and school_id = ?").param(school).query(String.class).single();
        assertThat(newData).contains(enrollmentsA.get(0) + ":43.25").contains(enrollmentsA.get(2) + ":-")
                .doesNotContain(enrollmentsA.get(1) + ":");   // unchanged rows are not in the audit
        // saving the same values again changes nothing and is not audited
        save(homeroom, "{\"version\":1,\"scores\":" + rows("43.25", "A", null) + "}").andExpect(status().isOk());
        assertThat(audits("score_sheets", "UPDATE")).isEqualTo(1);

        // the student's scores of the year
        mvc.perform(get("/api/v1/students/" + studentA0 + "/scores").param("academicYearId", String.valueOf(year))
                        .cookie(director))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scores", hasSize(1)))
                .andExpect(jsonPath("$.scores[0].score").value(43.25))
                .andExpect(jsonPath("$.scores[0].maxScore").value(50))
                .andExpect(jsonPath("$.scores[0].periodNameEn").value("December test"))
                .andExpect(jsonPath("$.scores[0].className").value("7A"));
        mvc.perform(get("/api/v1/students/" + studentA0 + "/scores").param("academicYearId", String.valueOf(year))
                .cookie(otherDirector)).andExpect(status().isNotFound());
    }

    @Test
    void everyRowRuleIsChecked() throws Exception {
        save(homeroom, "{\"scores\":" + rows("51", "10", "-1") + "}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SCORE_OUT_OF_RANGE"))
                .andExpect(jsonPath("$.detail").value("Score for Mathematics must be between 0 and 50."))
                .andExpect(jsonPath("$.errors", hasSize(2)))
                .andExpect(jsonPath("$.errors[0].field").value("scores[0].score"))
                .andExpect(jsonPath("$.errors[0].code").value("MAX_EXCEEDED"))
                .andExpect(jsonPath("$.errors[1].field").value("scores[2].score"))
                .andExpect(jsonPath("$.errors[1].code").value("MIN_VALUE"));
        save(homeroom, "{\"scores\":" + rows("10.125") + "}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SCORE_TOO_MANY_DECIMALS"))
                .andExpect(jsonPath("$.detail").value("Scores can have at most 2 decimal places."));
        save(homeroom, "{\"scores\":" + rows("10.50") + "}").andExpect(status().isOk());   // trailing zero is fine
        save(homeroom, "{\"version\":0,\"scores\":[{\"enrollmentId\":" + enrollmentsA.get(0)
                + ",\"score\":5,\"isAbsent\":true}]}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SCORE_WITH_ABSENT"));
        save(homeroom, "{\"version\":0,\"scores\":[{\"enrollmentId\":" + enrollmentsA.get(0) + "}]}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SCORE_REQUIRED"));
        save(homeroom, "{\"version\":0,\"scores\":[{\"enrollmentId\":" + enrollmentsA.get(0) + ",\"score\":1},"
                + "{\"enrollmentId\":" + enrollmentsA.get(0) + ",\"score\":2}]}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("scores[1].enrollmentId"));
        // only students of the sheet: not one who left before the test month ended, not another class's
        for (long other : new long[] {leaver, enrollmentB}) {
            save(homeroom, "{\"version\":0,\"scores\":[{\"enrollmentId\":" + other + ",\"score\":1}]}")
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("STUDENT_NOT_IN_CLASS"));
        }
        // nothing was written by the refused saves
        sheet(homeroom, classA, period, maths).andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.students[0].score").value(10.5));
    }

    @Test
    void subjectAndPeriodMustFitTheClass() throws Exception {
        save(director, classA, period, pe, "{\"scores\":[]}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SUBJECT_NOT_IN_CURRICULUM"))
                .andExpect(jsonPath("$.detail").value("Physical education is not taught in grade 7."));
        sheet(director, classA, otherYearPeriod, maths)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PERIOD_WRONG_YEAR"));
        sheet(director, 999_999_999L, period, maths).andExpect(status().isNotFound());
        sheet(director, classA, 999_999_999L, maths).andExpect(status().isNotFound());
        sheet(director, classA, period, 999_999_999L).andExpect(status().isNotFound());
    }

    @Test
    void onlyAssignedTeachersAndTheDirectorEnterScores() throws Exception {
        // the maths teacher of 7B: 7B yes, 7A no
        save(mathsTeacherB, classB, period, maths, "{\"scores\":[{\"enrollmentId\":" + enrollmentB + ",\"score\":30}]}")
                .andExpect(status().isOk());
        save(mathsTeacherB, "{\"scores\":" + rows("1") + "}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_ASSIGNED_TO_SUBJECT"))
                .andExpect(jsonPath("$.detail").value(containsString("Mathematics")));
        save(otherTeacher, "{\"scores\":" + rows("1") + "}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_ASSIGNED_TO_SUBJECT"));
        // a teacher of the school may look at the sheet, read-only
        sheet(otherTeacher, classA, period, maths)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.editable").value(false))
                .andExpect(jsonPath("$.notEditable").value("NOT_ASSIGNED_TO_SUBJECT"));
        // the director enters any subject of any class of the school
        save(director, "{\"scores\":" + rows("1", "2", "3") + "}").andExpect(status().isOk());
        // another school's director does not see the class at all
        sheet(otherDirector, classA, period, maths).andExpect(status().isNotFound());
        save(otherDirector, "{\"scores\":[]}").andExpect(status().isNotFound());
    }

    @Test
    void aLockPerSchoolMakesItsSheetsReadOnly() throws Exception {
        save(homeroom, "{\"scores\":" + rows("20", "21", "22") + "}").andExpect(status().isOk());
        // only the director of the school locks
        lock(homeroom, school, "lock", "{}").andExpect(status().isForbidden());
        lock(otherDirector, school, "lock", "{}").andExpect(status().isNotFound());
        lock(director, school, "lock", "{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locked").value(true))
                .andExpect(jsonPath("$.lockedAt").exists());
        lock(director, school, "lock", "{}").andExpect(status().isOk());   // twice: no change
        assertThat(audits("assessment_period_locks", "INSERT")).isEqualTo(1);

        sheet(homeroom, classA, period, maths)
                .andExpect(jsonPath("$.locked").value(true))
                .andExpect(jsonPath("$.editable").value(false))
                .andExpect(jsonPath("$.notEditable").value("PERIOD_LOCKED"));
        save(homeroom, "{\"version\":0,\"scores\":" + rows("25", "21", "22") + "}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PERIOD_LOCKED"))
                .andExpect(jsonPath("$.detail").value("December test is locked. Scores can no longer be changed."));
        save(director, "{\"version\":0,\"scores\":" + rows("25", "21", "22") + "}")
                .andExpect(status().isConflict());   // the director too: unlock first (UC-005 A-2)
        // the other school is not affected
        long otherEnrollment = jdbc.sql("select id from enrollments where class_id = ?").param(classOther)
                .query(Long.class).single();
        save(otherDirector, classOther, period, maths, "{\"scores\":[{\"enrollmentId\":" + otherEnrollment
                + ",\"score\":40}]}").andExpect(status().isOk());

        // the period list shows the lock of the school asked for
        String periods = "/api/v1/academic-years/" + year + "/assessment-periods";
        mvc.perform(get(periods).param("schoolId", String.valueOf(school)).cookie(director))
                .andExpect(jsonPath("$[0].locked").value(true));
        mvc.perform(get(periods).param("schoolId", String.valueOf(otherSchool)).cookie(otherDirector))
                .andExpect(jsonPath("$[0].locked").value(false));
        mvc.perform(get(periods).cookie(director)).andExpect(jsonPath("$[0].locked").value(false));
        mvc.perform(get(periods).param("schoolId", String.valueOf(school)).cookie(otherDirector))
                .andExpect(status().isNotFound());

        // unlock needs a reason, which is audited
        lock(director, school, "unlock", "{\"reason\":\"  \"}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("reason"))
                .andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));
        lock(director, school, "unlock", "{\"reason\":\"Wrong score for a student\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locked").value(false));
        assertThat(jdbc.sql("select cast(new_data as varchar(4000)) from audit_logs where table_name = "
                        + "'assessment_period_locks' and action = 'DELETE' and school_id = ?")
                .param(school).query(String.class).single()).contains("Wrong score for a student");
        save(homeroom, "{\"version\":0,\"scores\":" + rows("25", "21", "22") + "}").andExpect(status().isOk());
    }

    @Test
    void overviewShowsWhichSubjectsAreComplete() throws Exception {
        jdbc.sql("insert into curriculum_subjects (academic_year_id, grade_id, subject_id, max_score, coefficient, "
                + "is_counted_in_average, sort_order) values (?, 7, ?, 10, 1, false, 9)").param(year).param(pe).update();
        save(homeroom, "{\"scores\":" + rows("10", "A", "30") + "}").andExpect(status().isOk());
        save(homeroom, classA, period, pe, "{\"scores\":" + rows("5") + "}").andExpect(status().isOk());
        mvc.perform(get(url(classA) + "/overview").param("assessmentPeriodId", String.valueOf(period))
                        .cookie(director))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.students").value(3))
                .andExpect(jsonPath("$.locked").value(false))
                .andExpect(jsonPath("$.completeSubjects").value(1))
                .andExpect(jsonPath("$.subjects", hasSize(2)))
                .andExpect(jsonPath("$.subjects[0].subjectNameEn").value("Mathematics"))
                .andExpect(jsonPath("$.subjects[0].entered").value(2))
                .andExpect(jsonPath("$.subjects[0].absent").value(1))
                .andExpect(jsonPath("$.subjects[0].missing").value(0))
                .andExpect(jsonPath("$.subjects[0].complete").value(true))
                .andExpect(jsonPath("$.subjects[0].coefficient").value(2))
                .andExpect(jsonPath("$.subjects[1].entered").value(1))
                .andExpect(jsonPath("$.subjects[1].missing").value(2))
                .andExpect(jsonPath("$.subjects[1].complete").value(false))
                .andExpect(jsonPath("$.subjects[1].countedInAverage").value(false));
        mvc.perform(get(url(classA) + "/overview").param("assessmentPeriodId", String.valueOf(period))
                .cookie(otherDirector)).andExpect(status().isNotFound());

        // the whole school in one request: 7A has 1 of 2 subjects, 7B none (its one student has no score)
        String school = "/api/v1/schools/" + this.school + "/scores/overview";
        mvc.perform(get(school).param("assessmentPeriodId", String.valueOf(period)).cookie(director))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locked").value(false))
                .andExpect(jsonPath("$.completeClasses").value(0))
                .andExpect(jsonPath("$.classes", hasSize(2)))
                .andExpect(jsonPath("$.classes[0].className").value("7A"))
                .andExpect(jsonPath("$.classes[0].students").value(3))
                .andExpect(jsonPath("$.classes[0].subjects").value(2))
                .andExpect(jsonPath("$.classes[0].completeSubjects").value(1))
                .andExpect(jsonPath("$.classes[0].complete").value(false))
                .andExpect(jsonPath("$.classes[1].className").value("7B"))
                .andExpect(jsonPath("$.classes[1].students").value(1))
                .andExpect(jsonPath("$.classes[1].completeSubjects").value(0));
        save(homeroom, classA, period, pe, "{\"version\":0,\"scores\":" + rows("5", "6", "A") + "}")
                .andExpect(status().isOk());
        mvc.perform(get(school).param("assessmentPeriodId", String.valueOf(period)).cookie(director))
                .andExpect(jsonPath("$.completeClasses").value(1))
                .andExpect(jsonPath("$.classes[0].completeSubjects").value(2))
                .andExpect(jsonPath("$.classes[0].complete").value(true));
        mvc.perform(get(school).param("assessmentPeriodId", String.valueOf(period)).cookie(otherDirector))
                .andExpect(status().isNotFound());
        mvc.perform(get(school).param("assessmentPeriodId", "999999").cookie(director))
                .andExpect(status().isNotFound());
    }
}
