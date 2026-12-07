package kh.sms.classes;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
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
 * 학급·등록·수업 배정·교사 홈 통합 테스트.
 * Classes, enrollments, teaching assignments and teacher home (S2-T10).
 */
// req: FR-CLS-001..004, FR-CLS-006, BR-002, BR-004, API-CLS-01..08, API-CLS-10..12
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ClassApiIntegrationTest {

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
    private Cookie director;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        data = new TestAccounts(jdbc, passwords);
        school = data.school(data.district());          // teaches level 2 (grades 7–9)
        otherSchool = data.school(data.district());
        String d = TestAccounts.unique("director");
        data.user(d, false, "SCHOOL_DIRECTOR", "SCHOOL", school);
        director = TestAccounts.cookies(mvc, d)[0];
        String name = TestAccounts.unique("Y").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, date '2031-11-01', date '2032-08-31')")
                .param(name).update();
        year = jdbc.sql("select id from academic_years where name = ?").param(name).query(Long.class).single();
        jdbc.sql("update academic_years set is_current = false where is_current").update();
        jdbc.sql("update academic_years set is_current = true where id = ?").param(year).update();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Cookie who, String json) throws Exception {
        return mvc.perform(request.with(csrf()).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String createClass(String name, int grade) throws Exception {
        String body = send(post("/api/v1/schools/" + school + "/classes"), director, "{\"academicYearId\":" + year
                + ",\"gradeId\":" + grade + ",\"name\":\"" + name + "\"}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private long student(long schoolId, String nameKh, String gender) {
        String code = TestAccounts.unique("TMP-C");
        jdbc.sql("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values (?, ?, ?, ?, "
                + "date '2014-01-01')").param(code).param(schoolId).param(nameKh).param(gender).update();
        return jdbc.sql("select id from students where student_code = ?").param(code).query(Long.class).single();
    }

    private long staff(long schoolId, Long userId) {
        String code = TestAccounts.unique("SC");
        jdbc.sql("insert into staff (registered_school_id, staff_code, name_kh, user_id) values (?, ?, 'គ្រូ សុខា', ?)")
                .param(schoolId).param(code).param(userId).update();
        long id = jdbc.sql("select id from staff where staff_code = ?").param(code).query(Long.class).single();
        jdbc.sql("insert into school_staff (school_id, staff_id, position, start_date) values (?, ?, 'TEACHER', "
                + "date '2030-01-01')").param(schoolId).param(id).update();
        return id;
    }

    @Test
    void classesFollowGradeTrackNameAndHomeroomRules() throws Exception {
        String a = createClass("7A", 7);
        send(post("/api/v1/schools/" + school + "/classes"), director, "{\"academicYearId\":" + year
                + ",\"gradeId\":7,\"name\":\"7A\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Class 7A already exists in this school for this year."));
        send(post("/api/v1/schools/" + school + "/classes"), director, "{\"academicYearId\":" + year
                + ",\"gradeId\":2,\"name\":\"2A\"}")
                .andExpect(jsonPath("$.errors[0].field").value("gradeId"));
        send(post("/api/v1/schools/" + school + "/classes"), director, "{\"academicYearId\":" + year
                + ",\"gradeId\":8,\"trackId\":1,\"name\":\"8S\"}")
                .andExpect(jsonPath("$.errors[0].field").value("trackId"));
        send(post("/api/v1/schools/" + school + "/classes"), director, "{\"academicYearId\":" + year
                + ",\"gradeId\":8,\"name\":\"8N\",\"shift\":\"NIGHT\"}")
                .andExpect(jsonPath("$.errors[0].field").value("shift"));
        long outsider = staff(otherSchool, null);
        send(post("/api/v1/schools/" + school + "/classes"), director, "{\"academicYearId\":" + year
                + ",\"gradeId\":8,\"name\":\"8A\",\"homeroomId\":" + outsider + "}")
                .andExpect(jsonPath("$.code").value("TEACHER_NOT_IN_SCHOOL"))
                .andExpect(jsonPath("$.detail").value("គ្រូ សុខា does not work at this school."));

        long homeroom = staff(school, null);
        send(patch("/api/v1/classes/" + a), director, "{\"version\":0,\"homeroomId\":" + homeroom
                + ",\"room\":\"B-12\",\"shift\":\"AFTERNOON\"}")
                .andExpect(jsonPath("$.homeroomId").value(String.valueOf(homeroom)))
                .andExpect(jsonPath("$.shift").value("AFTERNOON"))
                .andExpect(jsonPath("$.version").value(1));
        send(patch("/api/v1/classes/" + a), director, "{\"version\":0,\"room\":\"X\"}")
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        createClass("7B", 7);
        send(patch("/api/v1/classes/" + a), director, "{\"version\":1,\"name\":\"7B\"}")
                .andExpect(jsonPath("$.code").value("CLASS_NAME_TAKEN"));
        send(patch("/api/v1/classes/" + a), director, "{\"version\":1,\"clearHomeroom\":true}")
                .andExpect(jsonPath("$.homeroomId").doesNotExist());

        // list for the current year (no year given), cached and cleared on change
        mvc.perform(get("/api/v1/schools/" + school + "/classes").cookie(director))
                .andExpect(jsonPath("$.academicYearId").value(String.valueOf(year)))
                .andExpect(jsonPath("$.items", hasSize(2)));
        createClass("9A", 9);
        mvc.perform(get("/api/v1/schools/" + school + "/classes").param("academicYearId", String.valueOf(year))
                        .cookie(director))
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.items[2].name").value("9A"));

        // another school's director sees nothing
        String other = TestAccounts.unique("dirB");
        data.user(other, false, "SCHOOL_DIRECTOR", "SCHOOL", otherSchool);
        Cookie directorB = TestAccounts.cookies(mvc, other)[0];
        mvc.perform(get("/api/v1/classes/" + a).cookie(directorB)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/schools/" + school + "/classes").cookie(directorB)).andExpect(status().isNotFound());
    }

    @Test
    void oneActiveEnrollmentMoveAndDropOut() throws Exception {
        String a = createClass("7A", 7);
        String b = createClass("7B", 7);
        String c8 = createClass("8A", 8);
        long sok = student(school, "សុខ", "M");
        long dara = student(school, "ដារា", "F");
        long foreign = student(otherSchool, "x", "M");

        send(post("/api/v1/classes/" + a + "/enrollments"), director, "{\"studentIds\":[" + sok + "," + dara
                + "],\"enrolledOn\":\"2031-11-01\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].nameKh").value("ដារា"));
        mvc.perform(get("/api/v1/classes/" + a).cookie(director))
                .andExpect(jsonPath("$.students").value(2))
                .andExpect(jsonPath("$.girls").value(1));
        // BR-002: already ACTIVE → nothing enrolled
        send(post("/api/v1/classes/" + b + "/enrollments"), director, "{\"studentIds\":[" + sok + "]}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_ENROLLED"))
                .andExpect(jsonPath("$.detail", org.hamcrest.Matchers.startsWith("សុខ is already studying in class 7A")));
        send(post("/api/v1/classes/" + b + "/enrollments"), director, "{\"studentIds\":[" + foreign + "]}")
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/schools/" + school + "/classes").cookie(director))
                .andExpect(jsonPath("$.items[0].students").value(2));

        long enrollment = jdbc.sql("select id from enrollments where student_id = ? and status = 'ACTIVE'")
                .param(sok).query(Long.class).single();
        send(post("/api/v1/enrollments/" + enrollment + "/move"), director, "{\"classId\":" + c8 + "}")
                .andExpect(jsonPath("$.code").value("GRADE_MISMATCH"));
        send(post("/api/v1/enrollments/" + enrollment + "/move"), director, "{\"classId\":" + b + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/api/v1/classes/" + a + "/students").cookie(director)).andExpect(jsonPath("$", hasSize(1)));
        // the list cache was cleared by the move
        mvc.perform(get("/api/v1/schools/" + school + "/classes").cookie(director))
                .andExpect(jsonPath("$.items[0].students").value(1))
                .andExpect(jsonPath("$.items[1].students").value(1));

        // BR-004: dropping out needs a reason; afterwards the enrollment is closed
        send(patch("/api/v1/enrollments/" + enrollment), director, "{\"version\":1,\"status\":\"DROPPED_OUT\"}")
                .andExpect(jsonPath("$.code").value("LEAVE_REASON_REQUIRED"));
        send(patch("/api/v1/enrollments/" + enrollment), director, "{\"version\":1,\"status\":\"TRANSFERRED_OUT\"}")
                .andExpect(jsonPath("$.errors[0].field").value("status"));
        send(patch("/api/v1/enrollments/" + enrollment), director, "{\"version\":1,\"status\":\"DROPPED_OUT\","
                + "\"leftOn\":\"2020-01-01\",\"leaveReason\":\"Family moved\"}")
                .andExpect(jsonPath("$.code").value("INVALID_DATE_RANGE"));
        send(patch("/api/v1/enrollments/" + enrollment), director, "{\"version\":1,\"status\":\"DROPPED_OUT\","
                + "\"leftOn\":\"2032-02-01\",\"leaveReason\":\"Family moved\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        send(patch("/api/v1/enrollments/" + enrollment), director, "{\"version\":2,\"isRepeater\":true}")
                .andExpect(jsonPath("$.code").value("ENROLLMENT_NOT_ACTIVE"));
        send(post("/api/v1/enrollments/" + enrollment + "/move"), director, "{\"classId\":" + a + "}")
                .andExpect(jsonPath("$.code").value("ENROLLMENT_NOT_ACTIVE"));
        // the student can be enrolled again elsewhere; not back into the class they left
        send(post("/api/v1/classes/" + b + "/enrollments"), director, "{\"studentIds\":[" + sok + "]}")
                .andExpect(jsonPath("$.code").value("ALREADY_ENROLLED"));
        send(post("/api/v1/classes/" + a + "/enrollments"), director, "{\"studentIds\":[" + sok + "],\"isRepeater\":true}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$[?(@.studentId == '" + sok + "')].repeater").value(true));
    }

    @Test
    void teachingAssignmentsAndTeacherHome() throws Exception {
        String a = createClass("7A", 7);
        String b = createClass("7B", 7);
        String subjectCode = TestAccounts.unique("SUB").replace(".", "_").toUpperCase();
        jdbc.sql("insert into subjects (code, name_kh, name_en) values (?, 'គណិតវិទ្យា', 'Math')").param(subjectCode)
                .update();
        long math = jdbc.sql("select id from subjects where code = ?").param(subjectCode).query(Long.class).single();
        jdbc.sql("insert into curriculum_subjects (academic_year_id, grade_id, subject_id, max_score) values (?, 7, ?, 50)")
                .param(year).param(math).update();

        String t = TestAccounts.unique("teacher");
        long userId = data.user(t, false, "TEACHER", "SCHOOL", school);
        long teacher = staff(school, userId);
        long outsider = staff(otherSchool, null);
        send(put("/api/v1/classes/" + a + "/teaching-assignments"), director, "{\"items\":[{\"subjectId\":999999,"
                + "\"staffId\":" + teacher + "}]}")
                .andExpect(jsonPath("$.errors[0].field").value("items[0].subjectId"));
        send(put("/api/v1/classes/" + a + "/teaching-assignments"), director, "{\"items\":[{\"subjectId\":" + math
                + ",\"staffId\":" + outsider + "}]}")
                .andExpect(jsonPath("$.code").value("TEACHER_NOT_IN_SCHOOL"));
        send(put("/api/v1/classes/" + a + "/teaching-assignments"), director, "{\"items\":[{\"subjectId\":" + math
                + ",\"staffId\":" + teacher + "}]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.subjectId == '" + math + "')].staffId").value(String.valueOf(teacher)));
        mvc.perform(get("/api/v1/classes/" + b + "/teaching-assignments").cookie(director))
                .andExpect(jsonPath("$[?(@.subjectId == '" + math + "')].staffId").value(org.hamcrest.Matchers
                        .contains((Object) null)));
        send(patch("/api/v1/classes/" + b), director, "{\"version\":0,\"homeroomId\":" + teacher + "}")
                .andExpect(status().isOk());

        Cookie teacherCookie = TestAccounts.cookies(mvc, t)[0];
        mvc.perform(get("/api/v1/me/teaching").cookie(teacherCookie))
                .andExpect(jsonPath("$.academicYearId").value(String.valueOf(year)))
                .andExpect(jsonPath("$.classes", hasSize(2)))
                .andExpect(jsonPath("$.classes[0].className").value("7B"))
                .andExpect(jsonPath("$.classes[0].homeroom").value(true))
                .andExpect(jsonPath("$.classes[0].subjects", hasSize(0)))
                .andExpect(jsonPath("$.classes[1].subjects[0].nameEn").value("Math"));
        // a teacher reads but cannot assign
        send(put("/api/v1/classes/" + a + "/teaching-assignments"), teacherCookie, "{\"items\":[]}")
                .andExpect(status().isForbidden());
        // a user without a staff record gets an empty home
        mvc.perform(get("/api/v1/me/teaching").cookie(director)).andExpect(jsonPath("$.classes", hasSize(0)));
    }
}
