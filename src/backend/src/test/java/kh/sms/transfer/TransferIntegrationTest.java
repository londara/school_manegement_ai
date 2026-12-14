package kh.sms.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
 * 전학: 요청·수락·거절·취소, 요약만 보기, 동시 수락, 학급·가족 따라가기.
 * Transfers: request, the receiving school's summary-only view, accept (one of two at once wins), reject and cancel
 * give the enrollment back, level change and leaving the system, and the family following the student.
 */
// req: S7-T04, FR-TRF-001..004, BR-010..014, API-TRF-01..04, PM 2026-12-10 (summary only)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TransferIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private InMemoryFastStore store;

    private TestAccounts data;
    private long schoolA;
    private long schoolB;
    private long class7A;
    private long class6A;
    private long class7B;
    private long classC;
    private Cookie directorA;
    private Cookie directorB;
    private Cookie directorC;
    private Cookie teacherA;
    private long student;
    private String studentCode;
    private Cookie parent;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        data = new TestAccounts(jdbc, passwords);
        long district = data.district();
        schoolA = data.school(district);
        schoolB = data.school(district);
        long schoolC = data.school(data.district());
        LocalDate today = LocalDate.now();
        String year = TestAccounts.unique("Y").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .params(year, today.minusDays(100), today.plusDays(200)).update();
        long yearId = jdbc.sql("select id from academic_years where name = ?").param(year).query(Long.class).single();
        class7A = createClass(schoolA, yearId, 7, "7A");
        class6A = createClass(schoolA, yearId, 6, "6A");
        class7B = createClass(schoolB, yearId, 7, "7B");
        classC = createClass(schoolC, yearId, 7, "7C");
        directorA = login("SCHOOL_DIRECTOR", schoolA);
        directorB = login("SCHOOL_DIRECTOR", schoolB);
        directorC = login("SCHOOL_DIRECTOR", schoolC);
        teacherA = login("TEACHER", schoolA);
        studentCode = TestAccounts.unique("TRF").toUpperCase();
        jdbc.sql("insert into students (student_code, school_id, name_kh, name_latin, gender, date_of_birth) "
                + "values (?, ?, 'ផ្ទេរ', 'Transfer', 'F', date '2013-03-04')").params(studentCode, schoolA).update();
        student = jdbc.sql("select id from students where student_code = ?").param(studentCode).query(Long.class)
                .single();
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) values (?, ?, ?, ?)")
                .params(student, class7A, schoolA, today.minusDays(90)).update();
        jdbc.sql("insert into prior_education_records (student_id, academic_year_name, grade_id, school_name_text, "
                + "result, average, entered_by) values (?, '2019-2020', 1, 'Old school', 'PROMOTED', 8.5, "
                + "(select min(id) from users))").param(student).update();
        String p = TestAccounts.unique("trf.parent");
        long parentUser = data.user(p, false, "PARENT", "SELF", null);
        jdbc.sql("insert into guardians (name_kh, registered_school_id, user_id, phone) values ('ម្តាយ', ?, ?, "
                + "'012999888')").params(schoolA, parentUser).update();
        jdbc.sql("insert into student_guardians (student_id, guardian_id, relationship, is_primary) "
                + "select ?, id, 'MOTHER', true from guardians where user_id = ?").params(student, parentUser).update();
        parent = TestAccounts.cookies(mvc, p)[0];
    }

    private Cookie login(String role, long school) throws Exception {
        String n = TestAccounts.unique("trf." + role.toLowerCase());
        data.user(n, false, role, "SCHOOL", school);
        return TestAccounts.cookies(mvc, n)[0];
    }

    private long createClass(long school, long yearId, int grade, String name) {
        jdbc.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, ?, ?)")
                .params(school, yearId, grade, name).update();
        return jdbc.sql("select id from classes where school_id = ? and name = ?").params(school, name)
                .query(Long.class).single();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Cookie who, String body) throws Exception {
        return mvc.perform(request.with(csrf()).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions request(Cookie who, String type, Long toSchool) throws Exception {
        return send(post("/api/v1/transfers"), who, "{\"studentId\":" + student + ",\"toSchoolId\":" + toSchool
                + ",\"transferType\":\"" + type + "\",\"reason\":\"Family moved\",\"transferLetterNo\":\"12/2026\"}");
    }

    private String requested(String type, Long toSchool) throws Exception {
        return JsonPath.read(request(directorA, type, toSchool).andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString(), "$.id");
    }

    private String enrollmentStatus(long classId) {
        return jdbc.sql("select status from enrollments where student_id = ? and class_id = ?")
                .params(student, classId).query(String.class).single();
    }

    @Test
    void theReceivingSchoolSeesASummaryAcceptsAndTheStudentMovesWithItsHistory() throws Exception {
        String id = requested("MID_YEAR", schoolB);
        assertThat(enrollmentStatus(class7A)).isEqualTo("TRANSFERRED_OUT");
        // BR-013: one waiting transfer per student
        request(directorA, "MID_YEAR", schoolB).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRANSFER_PENDING"));

        // the receiving school finds the student by code; only the summary
        mvc.perform(get("/api/v1/schools/" + schoolB + "/transfers").param("status", "REQUESTED")
                        .param("studentCode", studentCode.toLowerCase()).cookie(directorB))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].nameKh").value("ផ្ទេរ"))
                .andExpect(jsonPath("$.items[0].gradeId").value(7))
                .andExpect(jsonPath("$.items[0].transferLetterNo").value("12/2026"))
                .andExpect(jsonPath("$.items[0].phone").doesNotExist());
        mvc.perform(get("/api/v1/schools/" + schoolB + "/transfers").param("studentCode", "NOPE").cookie(directorB))
                .andExpect(jsonPath("$.items", hasSize(0)));
        mvc.perform(get("/api/v1/schools/" + schoolA + "/transfers").param("direction", "outgoing").cookie(directorA))
                .andExpect(jsonPath("$.items[*].id", hasItem(id)));
        mvc.perform(get("/api/v1/transfers/" + id).cookie(directorB)).andExpect(status().isOk())
                .andExpect(jsonPath("$.history[*].academicYear", hasItem("2019-2020")))
                .andExpect(jsonPath("$.history[0].result").value("PROMOTED"))
                .andExpect(jsonPath("$.history[0].average").doesNotExist());   // no scores before accepting
        // another school, a teacher, the list of a school outside the scope: nothing
        mvc.perform(get("/api/v1/transfers/" + id).cookie(directorC)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/schools/" + schoolB + "/transfers").cookie(directorC)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/transfers/" + id).cookie(teacherA)).andExpect(status().isForbidden());
        send(post("/api/v1/transfers/" + id + "/accept"), directorC, "{\"version\":0,\"classId\":" + classC + "}")
                .andExpect(status().isNotFound());
        // the sending school cannot accept; the receiving school only into its own class
        send(post("/api/v1/transfers/" + id + "/accept"), directorA, "{\"version\":0,\"classId\":" + class7A + "}")
                .andExpect(status().isNotFound());
        send(post("/api/v1/transfers/" + id + "/accept"), directorB, "{\"version\":0,\"classId\":" + class7A + "}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.errors[0].field").value("classId"));
        send(post("/api/v1/transfers/" + id + "/accept"), directorB, "{\"version\":5,\"classId\":" + class7B + "}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        send(post("/api/v1/transfers/" + id + "/accept"), directorB, "{\"version\":0,\"classId\":" + class7B + "}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        send(post("/api/v1/transfers/" + id + "/accept"), directorB, "{\"version\":1,\"classId\":" + class7B + "}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TRANSFER_NOT_PENDING"));

        // one record for life: same student, new enrollment at B, the old one stays at A (counted once)
        assertThat(jdbc.sql("select school_id from students where id = ?").param(student).query(Long.class).single())
                .isEqualTo(schoolB);
        assertThat(enrollmentStatus(class7B)).isEqualTo("ACTIVE");
        assertThat(enrollmentStatus(class7A)).isEqualTo("TRANSFERRED_OUT");
        assertThat(jdbc.sql("select count(*) from enrollments where student_id = ? and status = 'ACTIVE'")
                .param(student).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("select count(*) from student_transfers t join enrollments e on e.id = t.to_enrollment_id "
                + "where t.id = ? and e.class_id = ?").params(Long.parseLong(id), class7B).query(Long.class).single())
                .isEqualTo(1);
        // the family follows: the parent sees school B
        mvc.perform(get("/api/v1/me/children").cookie(parent)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].placement.schoolId").value(String.valueOf(schoolB)));
        // S7-SEC-01: once decided, neither school reads the student's yearly history through the transfer
        for (var school : List.of(directorA, directorB)) {
            mvc.perform(get("/api/v1/transfers/" + id).cookie(school)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.transfer.status").value("ACCEPTED"))
                    .andExpect(jsonPath("$.history", hasSize(0)));
        }
        // the new school now sees the student; audited as one accept
        mvc.perform(get("/api/v1/students/" + student).cookie(directorB)).andExpect(status().isOk());
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'student_transfers' and record_id = ? "
                + "and action in ('INSERT', 'ACCEPT')").param(Long.parseLong(id)).query(Long.class).single())
                .isEqualTo(2);
    }

    @Test
    void cancelAndRejectGiveTheEnrollmentBack() throws Exception {
        String first = requested("MID_YEAR", schoolB);
        send(post("/api/v1/transfers/" + first + "/cancel"), directorB, "{\"version\":0}")
                .andExpect(status().isNotFound());
        send(post("/api/v1/transfers/" + first + "/cancel"), directorA, "{\"version\":0}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(enrollmentStatus(class7A)).isEqualTo("ACTIVE");
        assertThat(jdbc.sql("select count(*) from enrollments where student_id = ? and left_on is null "
                + "and leave_reason is null").param(student).query(Long.class).single()).isEqualTo(1);

        String second = requested("MID_YEAR", schoolB);
        send(post("/api/v1/transfers/" + second + "/reject"), directorB, "{\"version\":0,\"reason\":\" \"}")
                .andExpect(status().isUnprocessableContent());
        send(post("/api/v1/transfers/" + second + "/reject"), directorA, "{\"version\":0,\"reason\":\"no\"}")
                .andExpect(status().isNotFound());
        send(post("/api/v1/transfers/" + second + "/reject"), directorB, "{\"version\":0,\"reason\":\"Class is full\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.rejectReason").value("Class is full"));
        assertThat(enrollmentStatus(class7A)).isEqualTo("ACTIVE");
        send(post("/api/v1/transfers/" + second + "/cancel"), directorA, "{\"version\":1}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TRANSFER_NOT_PENDING"));
        assertThat(jdbc.sql("select school_id from students where id = ?").param(student).query(Long.class).single())
                .isEqualTo(schoolA);
    }

    @Test
    void levelChangeAfterGrade6AndLeavingTheSystem() throws Exception {
        // a level change only after grade 6 or 9
        request(directorA, "LEVEL_CHANGE", schoolB).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("transferType"));
        jdbc.sql("update enrollments set class_id = ? where student_id = ?").params(class6A, student).update();
        String id = requested("LEVEL_CHANGE", schoolB);
        assertThat(jdbc.sql("select status || ':' || coalesce(cast(left_on as varchar), '-') from enrollments "
                + "where student_id = ?").param(student).query(String.class).single()).isEqualTo("COMPLETED:-");
        send(post("/api/v1/transfers/" + id + "/cancel"), directorA, "{\"version\":0}").andExpect(status().isOk());
        assertThat(enrollmentStatus(class6A)).isEqualTo("ACTIVE");

        // code review M-3: between two years the finished year stays complete (still counted at A for that year)
        String between = requested("BETWEEN_YEARS", schoolB);
        assertThat(jdbc.sql("select status || ':' || coalesce(cast(left_on as varchar), '-') from enrollments "
                + "where student_id = ?").param(student).query(String.class).single()).isEqualTo("COMPLETED:-");
        send(post("/api/v1/transfers/" + between + "/cancel"), directorA, "{\"version\":0}").andExpect(status().isOk());
        assertThat(enrollmentStatus(class6A)).isEqualTo("ACTIVE");

        // leaving the system: no receiving school, final at once
        request(directorA, "TO_OUTSIDE", schoolB).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("toSchoolId"));
        request(directorA, "MID_YEAR", null).andExpect(status().isUnprocessableContent());
        request(directorA, "MID_YEAR", schoolA).andExpect(status().isUnprocessableContent());
        request(directorA, "FROM_OUTSIDE", schoolB).andExpect(status().isUnprocessableContent());
        request(teacherA, "MID_YEAR", schoolB).andExpect(status().isForbidden());
        request(directorB, "MID_YEAR", schoolA).andExpect(status().isNotFound());   // not B's student
        request(directorA, "TO_OUTSIDE", null).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACCEPTED")).andExpect(jsonPath("$.toSchoolId").doesNotExist());
        assertThat(enrollmentStatus(class6A)).isEqualTo("TRANSFERRED_OUT");
    }

    @Test
    void ofTwoAcceptsAtOnceOnlyOneWins() throws Exception {
        String id = requested("MID_YEAR", schoolB);
        Callable<Integer> accept = () -> send(post("/api/v1/transfers/" + id + "/accept"), directorB,
                "{\"version\":0,\"classId\":" + class7B + "}").andReturn().getResponse().getStatus();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(accept));
            }
            List<Integer> codes = new ArrayList<>();
            for (Future<Integer> f : results) {
                codes.add(f.get());
            }
            assertThat(codes).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.sql("select count(*) from enrollments where student_id = ? and status = 'ACTIVE'")
                .param(student).query(Long.class).single()).isEqualTo(1);
    }

    // req: S7-T14 code review m-2
    @Test
    void acceptRefusesAPastYearsClassAndAFirstDayOutsideTheStay() throws Exception {
        LocalDate today = LocalDate.now();
        String old = TestAccounts.unique("O").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .params(old, today.minusDays(500), today.minusDays(150)).update();
        long oldYear = jdbc.sql("select id from academic_years where name = ?").param(old).query(Long.class).single();
        long pastClass = createClass(schoolB, oldYear, 7, "7Old");
        String id = requested("MID_YEAR", schoolB);
        String leftOn = jdbc.sql("select cast(left_on as varchar) from enrollments where student_id = ? and class_id = ?")
                .params(student, class7A).query(String.class).single();

        send(post("/api/v1/transfers/" + id + "/accept"), directorB, "{\"version\":0,\"classId\":" + pastClass + "}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.errors[0].field").value("classId"));
        send(post("/api/v1/transfers/" + id + "/accept"), directorB, "{\"version\":0,\"classId\":" + class7B
                + ",\"enrolledOn\":\"" + LocalDate.parse(leftOn).minusDays(1) + "\"}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("INVALID_DATE_RANGE"));
        send(post("/api/v1/transfers/" + id + "/accept"), directorB, "{\"version\":0,\"classId\":" + class7B
                + ",\"enrolledOn\":\"" + today.plusDays(201) + "\"}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("INVALID_DATE_RANGE"));
        assertThat(jdbc.sql("select count(*) from enrollments where student_id = ?").param(student).query(Long.class)
                .single()).isEqualTo(1);
        // the day A recorded as the last day is a valid first day at B
        send(post("/api/v1/transfers/" + id + "/accept"), directorB, "{\"version\":0,\"classId\":" + class7B
                + ",\"enrolledOn\":\"" + leftOn + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
    }

    // req: MN-09, CX-2-02 (release review)
    @Test
    void aClassOfNextYearStartsTheStudentOnTheFirstDayOfThatYear() throws Exception {
        LocalDate today = LocalDate.now();
        String next = TestAccounts.unique("N").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .params(next, today.plusDays(30), today.plusDays(330)).update();
        long nextYear = jdbc.sql("select id from academic_years where name = ?").param(next).query(Long.class).single();
        long nextClass = createClass(schoolB, nextYear, 7, "7Next");
        String id = requested("MID_YEAR", schoolB);

        // a first day before that year starts is refused
        send(post("/api/v1/transfers/" + id + "/accept"), directorB, "{\"version\":0,\"classId\":" + nextClass
                + ",\"enrolledOn\":\"" + today + "\"}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("INVALID_DATE_RANGE"));
        // with no date the student starts on the year's first day, not today
        send(post("/api/v1/transfers/" + id + "/accept"), directorB, "{\"version\":0,\"classId\":" + nextClass + "}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        assertThat(jdbc.sql("select enrolled_on from enrollments where student_id = ? and class_id = ?")
                .params(student, nextClass).query(LocalDate.class).single()).isEqualTo(today.plusDays(30));
    }

    // req: S7-T14 security review SEC-01 (rest)
    @Test
    void afterARejectTheReceivingSchoolNoLongerSeesTheDateOfBirth() throws Exception {
        String id = requested("MID_YEAR", schoolB);
        mvc.perform(get("/api/v1/schools/" + schoolB + "/transfers").cookie(directorB))
                .andExpect(jsonPath("$.items[0].dateOfBirth").value("2013-03-04"));
        send(post("/api/v1/transfers/" + id + "/reject"), directorB, "{\"version\":0,\"reason\":\"Class is full\"}")
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/schools/" + schoolB + "/transfers").cookie(directorB))
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].dateOfBirth").doesNotExist())
                .andExpect(jsonPath("$.items[0].nameKh").value("ផ្ទេរ"));
        mvc.perform(get("/api/v1/transfers/" + id).cookie(directorB)).andExpect(status().isOk())
                .andExpect(jsonPath("$.transfer.dateOfBirth").doesNotExist());
        // the sending school still sees its own student in full
        mvc.perform(get("/api/v1/schools/" + schoolA + "/transfers").param("direction", "outgoing").cookie(directorA))
                .andExpect(jsonPath("$.items[0].dateOfBirth").value("2013-03-04"));
        mvc.perform(get("/api/v1/transfers/" + id).cookie(directorA))
                .andExpect(jsonPath("$.transfer.dateOfBirth").value("2013-03-04"));
    }

    // req: S7-T14 code review m-8
    @Test
    void whenTheSendingSchoolEnrollsTheStudentAgainTheWaitingTransferCannotMakeASecondEnrollment() throws Exception {
        String accepted = requested("MID_YEAR", schoolB);
        // A takes the student back in another class while the transfer still waits
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) values (?, ?, ?, ?)")
                .params(student, class6A, schoolA, LocalDate.now()).update();
        send(post("/api/v1/transfers/" + accepted + "/accept"), directorB, "{\"version\":0,\"classId\":" + class7B + "}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_ENROLLED"));
        assertThat(jdbc.sql("select school_id from students where id = ?").param(student).query(Long.class).single())
                .isEqualTo(schoolA);

        // rejecting it then does not bring the first enrollment back: still exactly one ACTIVE
        send(post("/api/v1/transfers/" + accepted + "/reject"), directorB, "{\"version\":0,\"reason\":\"Went back\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
        assertThat(enrollmentStatus(class7A)).isEqualTo("TRANSFERRED_OUT");
        assertThat(enrollmentStatus(class6A)).isEqualTo("ACTIVE");

        // the same for a cancel by the sending school
        jdbc.sql("update enrollments set status = 'TRANSFERRED_OUT', left_on = ? where student_id = ? and class_id = ?")
                .params(LocalDate.now(), student, class6A).update();
        jdbc.sql("update enrollments set status = 'ACTIVE', left_on = null where student_id = ? and class_id = ?")
                .params(student, class7A).update();
        String cancelled = requested("MID_YEAR", schoolB);
        jdbc.sql("update enrollments set status = 'ACTIVE', left_on = null where student_id = ? and class_id = ?")
                .params(student, class6A).update();
        send(post("/api/v1/transfers/" + cancelled + "/cancel"), directorA, "{\"version\":0}")
                .andExpect(status().isOk());
        assertThat(enrollmentStatus(class7A)).isEqualTo("TRANSFERRED_OUT");
        assertThat(jdbc.sql("select count(*) from enrollments where student_id = ? and status = 'ACTIVE'")
                .param(student).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void theSendingSchoolFindsReceivingSchoolsAnywhere() throws Exception {
        String nameB = jdbc.sql("select name_kh from schools where id = ?").param(schoolB).query(String.class).single();
        mvc.perform(get("/api/v1/transfers/schools").param("q", nameB).cookie(directorA)).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem(String.valueOf(schoolB))))
                .andExpect(jsonPath("$[0].phone").doesNotExist());
        mvc.perform(get("/api/v1/transfers/schools").param("q", "x").cookie(directorA))
                .andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/v1/transfers/schools").param("q", nameB).cookie(teacherA))
                .andExpect(status().isForbidden());
    }
}
