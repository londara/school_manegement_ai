package kh.sms.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import kh.sms.jobs.JobQueue;
import kh.sms.jobs.JobWorker;
import kh.sms.report.application.ReportRefreshJob;
import kh.sms.shared.db.SystemScope;
import kh.sms.shared.redis.InMemoryFastStore;
import kh.sms.support.PostgresApiTestBase;
import kh.sms.support.TestAccounts;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 실제 PostgreSQL + RLS 위에서 API 통합 테스트.
 * API flows on real PostgreSQL with row-level security on (the app connects as a member of {@code sms_app}).
 * Each test covers a flow that only breaks on PostgreSQL — the Sprint 2 review found three such bugs.
 */
// req: RA-2-01, S3-T02, NFR-SEC-ACCESS, FR-STU-003, API-STU-04, API-STF-05, API-CLS-01, S3-T04
// The condition is repeated here: JUnit does not inherit it from the base class, so without SMS_TEST_PG_URL (a PC
// without the test database) the tests ran and failed instead of being skipped (found in S6, CI always sets it).
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "SMS_TEST_PG_URL", matches = ".+")
class PostgresApiIntegrationTest extends PostgresApiTestBase {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private InMemoryFastStore store;
    @Autowired
    private JobWorker worker;
    @Autowired
    private JobQueue jobs;
    @Autowired
    private kh.sms.auth.infrastructure.SessionRepository sessions;
    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactions;
    @Autowired
    private JdbcClient appJdbc;

    private JdbcClient owner;
    private TestAccounts data;
    private long schoolA;
    private long schoolB;
    private long year;
    private Cookie directorA;
    private Cookie directorB;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        owner = owner();
        data = new TestAccounts(owner, passwords);
        schoolA = data.school(data.district());
        schoolB = data.school(data.district());
        String a = TestAccounts.unique("pgA");
        String b = TestAccounts.unique("pgB");
        data.user(a, false, "SCHOOL_DIRECTOR", "SCHOOL", schoolA);
        data.user(b, false, "SCHOOL_DIRECTOR", "SCHOOL", schoolB);
        directorA = TestAccounts.cookies(mvc, a)[0];
        directorB = TestAccounts.cookies(mvc, b)[0];
        String name = TestAccounts.unique("Y").substring(0, 10);
        owner.sql("insert into academic_years (name, start_date, end_date) values (?, date '2040-11-01', date '2041-08-31')")
                .param(name).update();
        year = owner.sql("select id from academic_years where name = ?").param(name).query(Long.class).single();
        owner.sql("update academic_years set is_current = false where is_current").update();
        owner.sql("update academic_years set is_current = true where id = ?").param(year).update();
    }

    private long student(long school, String code) {
        owner.sql("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values (?, ?, 'pg', 'F', "
                + "date '2015-01-01')").param(code).param(school).update();
        return owner.sql("select id from students where student_code = ?").param(code).query(Long.class).single();
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Cookie who, String body) {
        return request.with(csrf()).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void importWithClassColumnRunsUnderRowLevelSecurity() throws Exception {
        // the critical Sprint 2 bug: checks outside a transaction saw no class and no existing code on PostgreSQL
        owner.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 7, '7A')")
                .param(schoolA).param(year).update();
        String takenCode = TestAccounts.unique("PGB").replace(".", "").toUpperCase();
        student(schoolB, takenCode);   // used at another school: invisible to director A, still a duplicate

        byte[] template = mvc.perform(get("/api/v1/students/import-template").cookie(directorA))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        String okFile = upload(fill(template, List.<String[]>of(
                row("", "ក " + takenCode, "7A"), row("", "ខ " + takenCode, "7A"), row("", "គ " + takenCode, "7A"))));
        String job = start(okFile);
        mvc.perform(get("/api/v1/jobs/" + job).cookie(directorA))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.result.students").value(3))
                .andExpect(jsonPath("$.result.enrollments").value(3));

        String badFile = upload(fill(template, List.<String[]>of(row(takenCode, "ឃ " + takenCode, "7A"))));
        String failed = start(badFile);
        mvc.perform(get("/api/v1/jobs/" + failed).cookie(directorA))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.error.code").value("IMPORT_ROW_ERRORS"));
        assertThat(owner.sql("select count(*) from students where school_id = ?").param(schoolA).query(Long.class)
                .single()).isEqualTo(3);
    }

    @Test
    void studentCodeUsedAtAnotherSchoolIsAConflictNotAServerError() throws Exception {
        String code = TestAccounts.unique("PGC").replace(".", "").toUpperCase();
        student(schoolB, code);
        mvc.perform(json(post("/api/v1/students"), directorA, "{\"schoolId\":" + schoolA + ",\"studentCode\":\"" + code
                        + "\",\"nameKh\":\"សុខា\",\"gender\":\"F\",\"dateOfBirth\":\"2015-02-02\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_CODE"));
    }

    @Test
    void staffMoveToAnotherSchoolByStaffCode() throws Exception {
        String code = TestAccounts.unique("PGS").replace(".", "");
        owner.sql("insert into staff (registered_school_id, staff_code, name_kh) values (?, ?, 'គ្រូ')").param(schoolA)
                .param(code).update();
        long staff = owner.sql("select id from staff where staff_code = ?").param(code).query(Long.class).single();
        owner.sql("insert into school_staff (school_id, staff_id, position, start_date) values (?, ?, 'TEACHER', "
                + "date '2040-11-01')").param(schoolA).param(staff).update();

        mvc.perform(get("/api/v1/staff/" + staff).cookie(directorB)).andExpect(status().isNotFound());
        mvc.perform(json(post("/api/v1/schools/" + schoolB + "/staff-assignments"), directorB, "{\"staffCode\":\"" + code
                        + "\",\"position\":\"TEACHER\",\"startDate\":\"2041-01-05\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/v1/staff/" + staff).cookie(directorB)).andExpect(status().isOk());
    }

    @Test
    void schoolScopeHidesOtherSchoolsRecords() throws Exception {
        owner.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 7, '7A')")
                .param(schoolA).param(year).update();
        owner.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 7, '7B')")
                .param(schoolB).param(year).update();
        long other = student(schoolB, TestAccounts.unique("PGH").replace(".", "").toUpperCase());

        mvc.perform(get("/api/v1/students/" + other).cookie(directorA)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/schools/" + schoolB + "/classes").cookie(directorA)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/schools/" + schoolA + "/classes").cookie(directorA))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].name").value("7A"));
    }

    @Test
    void aNewYearGetsItsAttendancePartitions() throws Exception {
        String admin = TestAccounts.unique("pgadmin");
        data.user(admin, false, "SUPER_ADMIN", "SYSTEM", null);
        Cookie superAdmin = TestAccounts.cookies(mvc, admin)[0];
        int start = 2300 + (int) (Math.random() * 600);
        String body = mvc.perform(json(post("/api/v1/academic-years"), superAdmin, "{\"name\":\"" + start + "-" + (start + 1)
                        + "\",\"startDate\":\"" + start + "-11-01\",\"endDate\":\"" + (start + 1) + "-08-31\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        assertThat(owner.sql("select count(*) from pg_class where relname in (?, ?, ?, ?, ?)")
                .param("attendance_sessions_y" + id).param("attendance_records_y" + id).param("score_sheets_y" + id)
                .param("scores_y" + id).param("student_results_y" + id).query(Long.class).single())
                .isEqualTo(5);
    }

    // req: S4-T03/T04 — scores through the app role: RLS on sheets / scores / locks, year partition, lock per school
    @Test
    void teacherSavesScoresAndTheLockHoldsUnderRowLevelSecurity() throws Exception {
        int y = 2300 + (int) (Math.random() * 600);
        String name = TestAccounts.unique("Q").substring(0, 10);
        owner.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)").param(name)
                .param(java.time.LocalDate.of(y, 11, 1)).param(java.time.LocalDate.of(y + 1, 8, 31)).update();
        long yr = owner.sql("select id from academic_years where name = ?").param(name).query(Long.class).single();
        owner.sql("select ensure_year_partitions(cast(? as integer))").param(yr).query((rs, n) -> 1).list();
        owner.sql("insert into semesters (academic_year_id, number, start_date, end_date) values (?, 1, ?, ?)")
                .param(yr).param(java.time.LocalDate.of(y, 11, 1)).param(java.time.LocalDate.of(y + 1, 3, 31)).update();
        owner.sql("""
                        insert into assessment_periods (academic_year_id, semester_id, period_type, period_month, name_kh,
                                                        name_en)
                        select ?, id, 'MONTHLY_TEST', 12, 'ធ្នូ', 'December test' from semesters where academic_year_id = ?""")
                .param(yr).param(yr).update();
        long period = owner.sql("select id from assessment_periods where academic_year_id = ?").param(yr)
                .query(Long.class).single();
        String code = TestAccounts.unique("PGS");
        owner.sql("insert into subjects (code, name_kh, name_en) values (?, 'គណិត', 'Maths')").param(code).update();
        long subject = owner.sql("select id from subjects where code = ?").param(code).query(Long.class).single();
        owner.sql("insert into curriculum_subjects (academic_year_id, grade_id, subject_id, max_score) values (?, 7, ?, 50)")
                .param(yr).param(subject).update();
        owner.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 7, '7S')")
                .param(schoolA).param(yr).update();
        long classId = owner.sql("select id from classes where school_id = ? and academic_year_id = ? and name = '7S'")
                .param(schoolA).param(yr).query(Long.class).single();
        long studentId = student(schoolA, TestAccounts.unique("PGQ").replace(".", "").toUpperCase());
        owner.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) values (?, ?, ?, ?)")
                .param(studentId).param(classId).param(schoolA).param(java.time.LocalDate.of(y, 11, 1)).update();
        long enrollment = owner.sql("select id from enrollments where student_id = ?").param(studentId)
                .query(Long.class).single();
        String t = TestAccounts.unique("pgscore");
        long userId = data.user(t, false, "TEACHER", "SCHOOL", schoolA);
        owner.sql("insert into staff (registered_school_id, name_kh, user_id) values (?, 'គ្រូ', ?)").param(schoolA)
                .param(userId).update();
        owner.sql("update classes set homeroom_staff_id = (select id from staff where user_id = ?) where id = ?")
                .param(userId).param(classId).update();
        Cookie teacher = TestAccounts.cookies(mvc, t)[0];
        String url = "/api/v1/classes/" + classId + "/scores";
        String p = String.valueOf(period);
        String s = String.valueOf(subject);

        mvc.perform(json(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url)
                        .param("assessmentPeriodId", p).param("subjectId", s), teacher,
                        "{\"scores\":[{\"enrollmentId\":" + enrollment + ",\"score\":47.25}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.students[0].score").value(47.25));
        // stored in the year's own partitions
        assertThat(owner.sql("select count(*) from scores_y" + yr).query(Long.class).single()).isEqualTo(1);
        assertThat(owner.sql("select count(*) from score_sheets_y" + yr).query(Long.class).single()).isEqualTo(1);
        mvc.perform(get(url + "/overview").param("assessmentPeriodId", p).cookie(directorA))
                .andExpect(jsonPath("$.completeSubjects").value(1));
        mvc.perform(get("/api/v1/schools/" + schoolA + "/scores/overview").param("assessmentPeriodId", p)
                        .cookie(directorA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.classes[0].completeSubjects").value(1))
                .andExpect(jsonPath("$.completeClasses").value(1));

        // the director locks for the school: the sheet becomes read-only
        mvc.perform(json(post("/api/v1/schools/" + schoolA + "/assessment-periods/" + period + "/lock"), directorA, "{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.locked").value(true));
        mvc.perform(json(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url)
                        .param("assessmentPeriodId", p).param("subjectId", s), teacher,
                        "{\"version\":0,\"scores\":[{\"enrollmentId\":" + enrollment + ",\"score\":40}]}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PERIOD_LOCKED"));
        mvc.perform(get("/api/v1/academic-years/" + yr + "/assessment-periods").param("schoolId",
                        String.valueOf(schoolA)).cookie(directorA))
                .andExpect(jsonPath("$[0].locked").value(true));
        // another school's director neither sees the class nor locks for school A
        mvc.perform(get(url).param("assessmentPeriodId", p).param("subjectId", s).cookie(directorB))
                .andExpect(status().isNotFound());
        mvc.perform(json(post("/api/v1/schools/" + schoolA + "/assessment-periods/" + period + "/unlock"), directorB,
                "{\"reason\":\"x\"}")).andExpect(status().isNotFound());
        assertThat(owner.sql("select count(*) from assessment_period_locks where assessment_period_id = ?").param(period)
                .query(Long.class).single()).isEqualTo(1);

        // S4-T05: the calculation job runs in the worker's system scope and writes into the year's partition
        String queued = mvc.perform(json(post("/api/v1/classes/" + classId + "/results/calculate"), directorA,
                        "{\"resultType\":\"PERIOD\",\"assessmentPeriodId\":" + period + "}"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        worker.runPending();
        mvc.perform(get("/api/v1/jobs/" + JsonPath.read(queued, "$.jobId")).cookie(directorA))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        assertThat(owner.sql("select count(*) from student_results_y" + yr).query(Long.class).single()).isEqualTo(1);
        mvc.perform(get("/api/v1/classes/" + classId + "/results").param("resultType", "PERIOD")
                        .param("assessmentPeriodId", p).cookie(directorA))
                .andExpect(jsonPath("$.rows[0].rank").value(1))
                .andExpect(jsonPath("$.rows[0].average").value(47.25));
        mvc.perform(get("/api/v1/classes/" + classId + "/results").param("resultType", "PERIOD")
                .param("assessmentPeriodId", p).cookie(directorB)).andExpect(status().isNotFound());

        // S5-T04: comment, publish and a confirmed recalculation through the app role (and the worker's scope)
        String resultId = String.valueOf(owner.sql("select id from student_results_y" + yr).query(Long.class).single());
        String commentUrl = "/api/v1/student-results/" + resultId + "/comment";
        mvc.perform(json(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(commentUrl), directorB,
                "{\"teacherComment\":\"x\"}")).andExpect(status().isNotFound());
        mvc.perform(json(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(commentUrl), teacher,
                "{\"teacherComment\":\"ល្អ\"}")).andExpect(status().isOk());
        String publish = "{\"resultType\":\"PERIOD\",\"assessmentPeriodId\":" + period + "}";
        mvc.perform(json(post("/api/v1/classes/" + classId + "/results/publish"), directorB, publish))
                .andExpect(status().isNotFound());
        mvc.perform(json(post("/api/v1/classes/" + classId + "/results/publish"), directorA, publish))
                .andExpect(status().isOk()).andExpect(jsonPath("$.publishCount").value(1));
        mvc.perform(json(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(commentUrl), teacher,
                "{\"teacherComment\":\"x\"}")).andExpect(jsonPath("$.code").value("COMMENT_LOCKED"));
        mvc.perform(json(post("/api/v1/classes/" + classId + "/results/calculate"), directorA, publish))
                .andExpect(jsonPath("$.code").value("RESULTS_ALREADY_PUBLISHED"));
        mvc.perform(json(post("/api/v1/classes/" + classId + "/results/calculate"), directorA,
                "{\"resultType\":\"PERIOD\",\"assessmentPeriodId\":" + period + ",\"confirmRepublish\":true}"))
                .andExpect(status().isAccepted());
        worker.runPending();
        assertThat(owner.sql("select count(*) from result_publications where class_id = ? and withdrawn_at is not null")
                .param(classId).query(Long.class).single()).isEqualTo(1);
        assertThat(owner.sql("select teacher_comment from student_results_y" + yr).query(String.class).single())
                .isEqualTo("ល្អ");
        mvc.perform(json(post("/api/v1/classes/" + classId + "/results/publish"), directorA, publish))
                .andExpect(status().isOk()).andExpect(jsonPath("$.publishCount").value(2));
        // S6-T07: the "results ready" jobs read the publication on PostgreSQL (int period / semester IDs: the
        // Sprint 6 E2E found them failing with "conversion to Long from int4", which H2 accepts)
        worker.runPending();
        assertThat(owner.sql("select count(*) from jobs where job_type = 'RESULTS_READY' and status <> 'SUCCEEDED'")
                .query(Long.class).single()).isZero();
        assertThat(owner.sql("select count(*) from jobs where job_type = 'RESULTS_READY'").query(Long.class).single())
                .isPositive();

        // S5-T05: the parent reads the published report book under the family rules; another parent gets 404
        String parentName = TestAccounts.unique("pgpar");
        long parentUser = data.user(parentName, false, "PARENT", "SELF", null);
        owner.sql("insert into guardians (name_kh, registered_school_id, user_id) values ('pg-g', ?, ?)").param(schoolA)
                .param(parentUser).update();
        owner.sql("insert into student_guardians (student_id, guardian_id, relationship) select ?, id, 'FATHER' from "
                + "guardians where user_id = ?").param(studentId).param(parentUser).update();
        String otherName = TestAccounts.unique("pgpar");
        data.user(otherName, false, "PARENT", "SELF", null);
        Cookie parent = TestAccounts.cookies(mvc, parentName)[0];
        Cookie otherParent = TestAccounts.cookies(mvc, otherName)[0];
        String bookUrl = "/api/v1/students/" + studentId + "/report-book";
        mvc.perform(get(bookUrl).param("academicYearId", String.valueOf(yr)).param("resultType", "PERIOD")
                        .param("assessmentPeriodId", p).cookie(parent))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subjects[0].marks[0].score").value(47.25))
                .andExpect(jsonPath("$.teacherComment").value("ល្អ"))
                .andExpect(jsonPath("$.homeroomTeacher").value("គ្រូ"))
                .andExpect(jsonPath("$.className").value("7S"));
        mvc.perform(get(bookUrl).param("academicYearId", String.valueOf(yr)).param("resultType", "PERIOD")
                .param("assessmentPeriodId", p).cookie(otherParent)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/students/" + studentId + "/results").param("academicYearId", String.valueOf(yr))
                .cookie(parent)).andExpect(jsonPath("$.length()").value(1));

        // S5-T06: the parent's PDF job stores the shared file (worker scope); the director downloads the same file
        // (files_report_book_read, V74); another parent cannot
        String pdfUrl = "/api/v1/students/" + studentId + "/report-book/pdf";
        mvc.perform(get(pdfUrl).param("academicYearId", String.valueOf(yr)).param("resultType", "PERIOD")
                .param("assessmentPeriodId", p).cookie(parent)).andExpect(status().isAccepted());
        worker.runPending();
        for (Cookie who : List.of(parent, directorA)) {
            String ready = mvc.perform(get(pdfUrl).param("academicYearId", String.valueOf(yr))
                            .param("resultType", "PERIOD").param("assessmentPeriodId", p).cookie(who))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            mvc.perform(get(JsonPath.<String>read(ready, "$.link.downloadUrl")).cookie(who))
                    .andExpect(status().isOk());
        }
        mvc.perform(get(pdfUrl).param("academicYearId", String.valueOf(yr)).param("resultType", "PERIOD")
                .param("assessmentPeriodId", p).cookie(otherParent)).andExpect(status().isNotFound());
        assertThat(owner.sql("select count(*) from report_book_files where enrollment_id = ?").param(enrollment)
                .query(Long.class).single()).isEqualTo(1);

        // S5-T07: the parent's own screens under the family rules (API-PAR); other families get 404
        mvc.perform(get("/api/v1/me/children").cookie(parent)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].studentId").value(String.valueOf(studentId)))
                .andExpect(jsonPath("$[0].placement.className").value("7S"));
        mvc.perform(get("/api/v1/me/children").cookie(otherParent)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/me/children/" + studentId + "/summary").cookie(parent)).andExpect(status().isOk())
                .andExpect(jsonPath("$.latestResult.resultType").value("PERIOD"));
        mvc.perform(get("/api/v1/me/children/" + studentId + "/summary").cookie(otherParent))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/me/children/" + studentId + "/attendance").param("month", y + "-12").cookie(parent))
                .andExpect(status().isOk()).andExpect(jsonPath("$.month").value(y + "-12"));
        mvc.perform(get("/api/v1/me/children/" + studentId + "/report-book").param("academicYearId", String.valueOf(yr))
                        .param("resultType", "PERIOD").param("assessmentPeriodId", p).cookie(parent))
                .andExpect(status().isOk()).andExpect(jsonPath("$.className").value("7S"));

        // S5-T07: logins made by the school (guardian visible through the student); another school gets 404
        owner.sql("insert into guardians (name_kh, registered_school_id) values ('pg-m', ?)").param(schoolA).update();
        long mother = owner.sql("select id from guardians where name_kh = 'pg-m' and registered_school_id = ?")
                .param(schoolA).query(Long.class).single();
        owner.sql("insert into student_guardians (student_id, guardian_id, relationship) values (?, ?, 'MOTHER')")
                .param(studentId).param(mother).update();
        mvc.perform(json(post("/api/v1/guardians/" + mother + "/account"), directorB, "{}"))
                .andExpect(status().isNotFound());
        mvc.perform(json(post("/api/v1/guardians/" + mother + "/account"), directorA, "{}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.username").value(matchesPattern("p" + mother + "-[a-z2-9]{5}")));
        assertThat(owner.sql("select user_id is not null from guardians where id = ?").param(mother)
                .query(Boolean.class).single()).isTrue();
        mvc.perform(json(post("/api/v1/students/" + studentId + "/account"), directorA, "{}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("STUDENT_LOGIN_NOT_ALLOWED"));
    }

    // req: S6-T03/T08 — a district announcement with Telegram on PostgreSQL: the fan-out job and the remove read the
    // int / smallint area IDs (the Sprint 6 E2E found both failing with "conversion to Long from int4")
    @Test
    void districtAnnouncementFansOutAndIsRemovedOnPostgres() throws Exception {
        long district = owner.sql("select district_id from schools where id = ?").param(schoolA).query(Long.class)
                .single();
        String officerName = TestAccounts.unique("pgoff");
        data.user(officerName, false, "DISTRICT_OFFICER", "DISTRICT", district);
        Cookie officer = TestAccounts.cookies(mvc, officerName)[0];
        String body = mvc.perform(json(post("/api/v1/announcements"), officer, "{\"districtId\":" + district
                        + ",\"audience\":\"ALL\",\"title\":\"PG news\",\"body\":\"x\",\"sendTelegram\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        worker.runPending();
        assertThat(owner.sql("select count(*) from jobs where job_type = 'ANNOUNCEMENT_TELEGRAM' and status <> "
                + "'SUCCEEDED'").query(Long.class).single()).isZero();
        mvc.perform(json(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                        "/api/v1/announcements/" + JsonPath.read(body, "$.id")), officer, "{}"))
                .andExpect(status().isNoContent());
    }

    // req: S7-T04, ADR-011, PM 2026-12-10 — a transfer under row-level security: the receiving school lists and
    // opens the waiting transfer (summary through system reads) but not the student; accepting moves the student
    // (system write after the scope check); then school B sees the student and school A no longer does
    @Test
    void transferUnderRowLevelSecurity() throws Exception {
        owner.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 8, '8T'), "
                + "(?, ?, 8, '8T')").param(schoolA).param(year).param(schoolB).param(year).update();
        long classA = owner.sql("select id from classes where school_id = ? and name = '8T'").param(schoolA)
                .query(Long.class).single();
        long classB = owner.sql("select id from classes where school_id = ? and name = '8T'").param(schoolB)
                .query(Long.class).single();
        String code = TestAccounts.unique("PGT").replace(".", "").toUpperCase();
        long moving = student(schoolA, code);
        owner.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) values (?, ?, ?, "
                + "date '2040-11-01')").param(moving).param(classA).param(schoolA).update();
        // S7-T06: A enters a national exam result under RLS (jsonb subject grades)
        String exam = JsonPath.read(mvc.perform(json(post("/api/v1/schools/" + schoolA + "/national-exams"), directorA,
                        "{\"studentCode\":\"" + code + "\",\"academicYearId\":" + year + ",\"examType\":\"GRADE_9\","
                        + "\"overallGrade\":\"C\",\"subjectGrades\":{\"MATH\":\"B\"}}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.subjectGrades.MATH").value("B"))
                .andReturn().getResponse().getContentAsString(), "$.examResultId");

        String body = mvc.perform(json(post("/api/v1/transfers"), directorA, "{\"studentId\":" + moving
                        + ",\"toSchoolId\":" + schoolB + ",\"transferType\":\"MID_YEAR\",\"reason\":\"moved\","
                        + "\"leftOn\":\"2041-01-10\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.studentCode").value(code))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        mvc.perform(get("/api/v1/students/" + moving).cookie(directorB)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/schools/" + schoolB + "/transfers").param("studentCode", code).cookie(directorB))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].gradeId").value(8));
        mvc.perform(get("/api/v1/transfers/" + id).cookie(directorB)).andExpect(status().isOk())
                .andExpect(jsonPath("$.history[0].gradeId").value(8))
                .andExpect(jsonPath("$.history[0].status").value("TRANSFERRED_OUT"));
        // the first day at B is after the last day at A (code review m-2); this test's years lie in the future
        mvc.perform(json(post("/api/v1/transfers/" + id + "/accept"), directorB, "{\"version\":0,\"classId\":"
                        + classB + ",\"enrolledOn\":\"2041-01-11\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        mvc.perform(get("/api/v1/students/" + moving).cookie(directorB)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/students/" + moving).cookie(directorA)).andExpect(status().isNotFound());
        assertThat(owner.sql("select school_id || ':' || status from enrollments where student_id = ? order by id")
                .param(moving).query(String.class).list())
                .containsExactly(schoolA + ":TRANSFERRED_OUT", schoolB + ":ACTIVE");
        assertThat(owner.sql("select count(*) from audit_logs where table_name = 'student_transfers' and record_id = ?")
                .param(Long.parseLong(id)).query(Long.class).single()).isEqualTo(2);

        // S7-T05: the new school adds a prior year under RLS and reads the whole timeline, A's year included
        mvc.perform(json(post("/api/v1/students/" + moving + "/prior-education"), directorB,
                        "{\"academicYear\":\"2020-2021\",\"gradeId\":1,\"schoolId\":" + schoolA + ",\"result\":\"PROMOTED\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.schoolId").value(String.valueOf(schoolA)));
        mvc.perform(get("/api/v1/students/" + moving + "/history").cookie(directorB)).andExpect(status().isOk())
                .andExpect(jsonPath("$.years[0].source").value("PRIOR"))
                .andExpect(jsonPath("$.years[1].schoolId").value(String.valueOf(schoolA)))
                .andExpect(jsonPath("$.years[1].status").value("TRANSFERRED_OUT"))
                .andExpect(jsonPath("$.years[2].status").value("ACTIVE"))
                .andExpect(jsonPath("$.transfers[0].status").value("ACCEPTED"));
        mvc.perform(get("/api/v1/students/" + moving + "/history").cookie(directorA)).andExpect(status().isNotFound());
        // S7-T06: the result stays on A's list and A still corrects it after the student left; B reads it
        mvc.perform(json(put("/api/v1/national-exams/" + exam), directorA, "{\"overallGrade\":\"B\",\"version\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.overallGrade").value("B"));
        mvc.perform(get("/api/v1/schools/" + schoolA + "/national-exams").param("academicYearId", String.valueOf(year))
                        .param("examType", "GRADE_9").cookie(directorA))
                .andExpect(status().isOk()).andExpect(jsonPath("$.results[0].studentCode").value(code));
        mvc.perform(get("/api/v1/students/" + moving + "/national-exams").cookie(directorB)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].overallGrade").value("B"));
    }

    // req: S5-T08 — promotion through the app role: preview as the director, the job in worker scope
    @Test
    void promotionUnderRowLevelSecurity() throws Exception {
        String name = TestAccounts.unique("N").substring(0, 10);
        owner.sql("insert into academic_years (name, start_date, end_date) values (?, date '2041-11-01', "
                + "date '2042-08-31')").param(name).update();
        long next = owner.sql("select id from academic_years where name = ?").param(name).query(Long.class).single();
        for (long y : List.of(year, next)) {
            owner.sql("select ensure_year_partitions(cast(? as integer))").param(y).query((rs, n) -> 1).list();
        }
        owner.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 9, '9P'), "
                + "(?, ?, 9, '9P')").param(schoolA).param(year).param(schoolA).param(next).update();
        long from = owner.sql("select id from classes where school_id = ? and academic_year_id = ? and name = '9P'")
                .param(schoolA).param(year).query(Long.class).single();
        long to = owner.sql("select id from classes where school_id = ? and academic_year_id = ? and name = '9P'")
                .param(schoolA).param(next).query(Long.class).single();
        long pass = student(schoolA, TestAccounts.unique("PGP"));
        long fail = student(schoolA, TestAccounts.unique("PGP"));
        for (long s : List.of(pass, fail)) {
            owner.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) values (?, ?, ?, "
                    + "date '2040-11-01')").param(s).param(from).param(schoolA).update();
            owner.sql("""
                            insert into student_results (academic_year_id, school_id, class_id, enrollment_id, result_type,
                                                         total_score, average, average_percent, class_rank, class_size)
                            select ?, ?, ?, id, 'YEAR', 1, 1, ?, 1, 2 from enrollments where student_id = ?""")
                    .param(year).param(schoolA).param(from).param(s == pass ? 60 : 20).param(s).update();
        }
        String body = "{\"academicYearId\":" + year + ",\"nextAcademicYearId\":" + next + ",\"classes\":[{\"classId\":"
                + from + ",\"repeatToClassId\":" + to + "}]}";
        mvc.perform(json(post("/api/v1/schools/" + schoolA + "/promotion?dryRun=true"), directorA, body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.classes[0].graduated").value(1))
                .andExpect(jsonPath("$.classes[0].repeat").value(1));
        mvc.perform(json(post("/api/v1/schools/" + schoolA + "/promotion?dryRun=true"), directorB, body))
                .andExpect(status().isNotFound());
        mvc.perform(json(post("/api/v1/schools/" + schoolA + "/promotion"), directorA, body))
                .andExpect(status().isAccepted());
        worker.runPending();
        assertThat(owner.sql("select e.student_id, e.is_repeater from enrollments e where e.class_id = ?").param(to)
                .query((rs, n) -> rs.getLong(1) + ":" + rs.getBoolean(2)).list()).containsExactly(fail + ":true");
        assertThat(owner.sql("select year_result from enrollments where class_id = ? and status = 'COMPLETED' "
                + "order by year_result").param(from).query(String.class).list()).containsExactly("GRADUATED", "REPEAT");
    }

    // req: S3-T06/T07 — attendance through the app role: RLS on sessions / records, year partition, teacher check
    @Test
    void homeroomTeacherSavesAttendanceUnderRowLevelSecurity() throws Exception {
        java.time.LocalDate today = kh.sms.shared.config.SchoolTime.today(java.time.Clock.systemUTC());
        java.time.LocalDate day = today.getDayOfWeek() == java.time.DayOfWeek.SUNDAY ? today.minusDays(1) : today;
        String name = TestAccounts.unique("N").substring(0, 10);
        owner.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)").param(name)
                .param(today.minusDays(100)).param(today.plusDays(100)).update();
        long now = owner.sql("select id from academic_years where name = ?").param(name).query(Long.class).single();
        owner.sql("select ensure_attendance_partitions(cast(? as integer))").param(now).query((rs, n) -> 1).list();
        owner.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 7, '7T')")
                .param(schoolA).param(now).update();
        long classId = owner.sql("select id from classes where school_id = ? and name = '7T'").param(schoolA)
                .query(Long.class).single();
        long studentId = student(schoolA, TestAccounts.unique("PGT").replace(".", "").toUpperCase());
        owner.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) values (?, ?, ?, ?)")
                .param(studentId).param(classId).param(schoolA).param(today.minusDays(100)).update();
        long enrollment = owner.sql("select id from enrollments where student_id = ?").param(studentId)
                .query(Long.class).single();
        String t = TestAccounts.unique("pgteacher");
        long userId = data.user(t, false, "TEACHER", "SCHOOL", schoolA);
        owner.sql("insert into staff (registered_school_id, name_kh, user_id) values (?, 'គ្រូ', ?)").param(schoolA)
                .param(userId).update();
        owner.sql("update classes set homeroom_staff_id = (select id from staff where user_id = ?) where id = ?")
                .param(userId).param(classId).update();
        Cookie teacher = TestAccounts.cookies(mvc, t)[0];

        mvc.perform(json(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                        "/api/v1/classes/" + classId + "/attendance").param("date", day.toString()), teacher,
                        "{\"absences\":[{\"enrollmentId\":" + enrollment + ",\"status\":\"LATE\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taken").value(true))
                .andExpect(jsonPath("$.totals.late").value(1));
        // stored in the year's own partition
        assertThat(owner.sql("select count(*) from attendance_records_y" + now).query(Long.class).single()).isEqualTo(1);
        mvc.perform(get("/api/v1/schools/" + schoolA + "/attendance/daily").param("date", day.toString())
                        .cookie(directorA))
                .andExpect(jsonPath("$.taken").value(1))
                .andExpect(jsonPath("$.late").value(1));
        // another school's director sees nothing
        mvc.perform(get("/api/v1/classes/" + classId + "/attendance").param("date", day.toString()).cookie(directorB))
                .andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------------------------------------

    private static String[] row(String code, String nameKh, String className) {
        return new String[] {code, nameKh, null, "M", "2015-03-03", null, null, null, className, null, null, null};
    }

    private static byte[] fill(byte[] template, List<String[]> rows) throws Exception {
        try (Workbook book = new XSSFWorkbook(new ByteArrayInputStream(template));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = book.getSheetAt(0);
            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r + 1);
                String[] values = rows.get(r);
                for (int c = 0; c < values.length; c++) {
                    if (values[c] != null && !values[c].isEmpty()) {
                        row.createCell(c).setCellValue(values[c]);
                    }
                }
            }
            book.write(out);
            return out.toByteArray();
        }
    }

    private String upload(byte[] content) throws Exception {
        String body = mvc.perform(multipart("/api/v1/files/uploads").file(new MockMultipartFile("file", "list.xlsx",
                        "application/octet-stream", content)).with(csrf()).cookie(directorA))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private String start(String fileId) throws Exception {
        String body = mvc.perform(json(post("/api/v1/schools/" + schoolA + "/students/import"), directorA,
                        "{\"fileId\":" + fileId + "}"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        worker.runPending();
        return JsonPath.read(body, "$.jobId");
    }

    // req: S7-T07 — the nightly refresh writes with system scope; dashboards and reports read the summary under RLS
    @Test
    void reportsReadTheNightlySummaryUnderRowLevelSecurity() throws Exception {
        owner.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 7, '7R')")
                .param(schoolA).param(year).update();
        long classId = owner.sql("select id from classes where school_id = ? and name = '7R'").param(schoolA)
                .query(Long.class).single();
        long pupil = student(schoolA, TestAccounts.unique("PGR").replace(".", "").toUpperCase());
        owner.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) values (?, ?, ?, "
                + "date '2040-11-01')").param(pupil).param(classId).param(schoolA).update();
        SystemScope.run(() -> jobs.enqueueAt(ReportRefreshJob.TYPE, null, new ReportRefreshJob.Payload(year), null));
        worker.runPending();
        assertThat(owner.sql("select status from report_refresh_runs where academic_year_id = ? order by id desc "
                + "limit 1").param(year).query(String.class).single()).isEqualTo("SUCCEEDED");

        long district = owner.sql("select district_id from schools where id = ?").param(schoolA).query(Long.class)
                .single();
        String officerName = TestAccounts.unique("pg.rpt.officer");
        data.user(officerName, false, "DISTRICT_OFFICER", "DISTRICT", district);
        Cookie officer = TestAccounts.cookies(mvc, officerName)[0];
        mvc.perform(get("/api/v1/districts/" + district + "/dashboard").param("academicYearId", String.valueOf(year))
                        .cookie(officer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totals.studentsTotal").value(1))
                .andExpect(jsonPath("$.dataAsOf").exists());
        mvc.perform(get("/api/v1/reports/enrollment").param("scope", "SCHOOL").param("id", String.valueOf(schoolA))
                        .param("academicYearId", String.valueOf(year)).cookie(directorA))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].totals.studentsTotal").value(1));
        mvc.perform(get("/api/v1/reports/enrollment").param("scope", "SCHOOL").param("id", String.valueOf(schoolA))
                        .param("academicYearId", String.valueOf(year)).cookie(directorB))
                .andExpect(status().isNotFound());
        // one row for the school's one grade (a second refresh would replace it, not add)
        assertThat(owner.sql("select count(*) from report_school_grade_summary where school_id = ? and "
                + "academic_year_id = ?").param(schoolA).param(year).query(Long.class).single()).isEqualTo(1);

        // S7-T08 (RA-6-01): the officer's district export runs as a job and its file (no school) is the officer's
        String job = JsonPath.read(mvc.perform(json(post("/api/v1/reports/enrollment/export"), officer,
                        "{\"format\":\"XLSX\",\"scope\":\"DISTRICT\",\"id\":" + district + ",\"academicYearId\":" + year
                                + "}"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString(), "$.jobId");
        worker.runPending();
        String view = mvc.perform(get("/api/v1/jobs/" + job).cookie(officer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED")).andReturn().getResponse().getContentAsString();
        String fileId = JsonPath.read(view, "$.resultFileId");
        mvc.perform(get("/api/v1/files/" + fileId).cookie(officer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.downloadUrl").exists());
        mvc.perform(get("/api/v1/files/" + fileId).cookie(directorA)).andExpect(status().isNotFound());
    }

    // req: S7-T09, NFR-OPS-RET — the app role cannot delete login history (append-only): V81's function does it;
    // partitions are made ahead; the audit view reads under RLS as the app role.
    // req: N3-05, release re-review N-01
    @Test
    void aSessionFamilyLockDoesNotDependOnAnyRowStillExisting() throws Exception {
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(transactions);
        // a family without rows: the retention job may have deleted the row the old lock relied on
        java.util.UUID family = java.util.UUID.randomUUID();
        java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        Thread holder = new Thread(() -> SystemScope.run(() -> tx.execute(s -> {
            sessions.lockFamily(family);
            held.countDown();
            try {
                done.await(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        })));
        holder.start();
        assertThat(held.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> SystemScope.run(() -> tx.execute(s -> {
                appJdbc.sql("set local lock_timeout = '300ms'").update();
                sessions.lockFamily(family);
                return null;
            }))).isInstanceOf(org.springframework.dao.DataAccessException.class);
        } finally {
            done.countDown();
            holder.join(10_000);
        }
        // once the first transaction ends, the family can be locked again
        SystemScope.run(() -> tx.execute(s -> {
            sessions.lockFamily(family);
            return null;
        }));
    }

    @Test
    void retentionRemovesOldLoginHistoryAndTheAuditViewReadsAsTheAppRole() throws Exception {
        long userId = data.user(TestAccounts.unique("pg.ret"), false, null, null, null);
        String oldTry = TestAccounts.unique("pg.old");
        String newTry = TestAccounts.unique("pg.new");
        owner.sql("insert into login_history (user_id, username_tried, success, created_at) values "
                + "(?, ?, true, now() - interval '400 days'), (?, ?, true, now() - interval '10 days')")
                .param(userId).param(oldTry).param(userId).param(newTry).update();
        long job = SystemScope.run(() -> jobs.enqueueAt(kh.sms.retention.RetentionJob.TYPE, null,
                new kh.sms.retention.RetentionJob.Payload(), null));
        worker.runPending();
        assertThat(owner.sql("select status from jobs where id = ?").param(job).query(String.class).single())
                .isEqualTo("SUCCEEDED");
        assertThat(owner.sql("select count(*) from login_history where username_tried = ?").param(oldTry)
                .query(Long.class).single()).isZero();
        assertThat(owner.sql("select count(*) from login_history where username_tried = ?").param(newTry)
                .query(Long.class).single()).isEqualTo(1);
        String ahead = java.time.YearMonth.now(java.time.ZoneOffset.UTC).plusMonths(3)
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMM"));
        assertThat(owner.sql("select count(*) from pg_class where relname = ?").param("audit_logs_p" + ahead)
                .query(Long.class).single()).isEqualTo(1);

        long recordId = System.nanoTime();
        owner.sql("insert into audit_logs (user_id, school_id, action, table_name, record_id, new_data, hash) values "
                        + "(?, ?, 'UPDATE', 'students', ?, '{\"phone\":\"012345678\"}'::jsonb, ?), "
                        + "(?, ?, 'UPDATE', 'students', ?, '{\"phone\":\"012345678\"}'::jsonb, ?)")
                .param(userId).param(schoolA).param(recordId).param("0".repeat(64))
                .param(userId).param(schoolB).param(recordId).param("0".repeat(64)).update();
        mvc.perform(get("/api/v1/audit-logs").param("tableName", "students").param("recordId", String.valueOf(recordId))
                        .cookie(directorA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].newData.phone").value("012 *** 678"));
    }
}
