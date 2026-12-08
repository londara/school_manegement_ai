package kh.sms.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.redis.InMemoryFastStore;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 출결 API 통합 테스트: 시트, 규칙, 정정 감사, 현황·합계, 수업일·공휴일.
 * Attendance API: the sheet, every rule (assignment, 3-day window, director, future, outside the year, non-school
 * day, enrolled students only), audited corrections, reports, school days and holidays. Dates are computed from
 * today in Cambodia so the test works on any day of the week.
 */
// req: FR-ATT-001..006, BR-020..026, AMB-001, API-ATT-01..05, S3-T05..07
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AttendanceApiIntegrationTest {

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

    private TestAccounts data;
    private long school;
    private long year;
    private long classA;
    private long classB;
    private List<Long> enrollmentsA;
    private long enrollmentB;
    private long studentA0;
    private Cookie director;
    private Cookie teacher;
    private Cookie otherTeacher;
    private LocalDate today;

    /** The latest school day (Monday–Saturday) on or before the date. */
    private static LocalDate schoolDayOnOrBefore(LocalDate date) {
        return date.getDayOfWeek() == DayOfWeek.SUNDAY ? date.minusDays(1) : date;
    }

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        caches.getCache("school-calendar").clear();
        today = SchoolTime.today(Clock.systemUTC());
        data = new TestAccounts(jdbc, passwords);
        school = data.school(data.district());
        String name = TestAccounts.unique("A").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .param(name).param(today.minusDays(200)).param(today.plusDays(100)).update();
        year = jdbc.sql("select id from academic_years where name = ?").param(name).query(Long.class).single();
        classA = createClass("7A");
        classB = createClass("7B");
        enrollmentsA = List.of(enroll(classA, "ដារា"), enroll(classA, "សុខា"), enroll(classA, "វណ្ណា"));
        studentA0 = jdbc.sql("select student_id from enrollments where id = ?").param(enrollmentsA.get(0))
                .query(Long.class).single();
        enrollmentB = enroll(classB, "បុប្ផា");

        String d = TestAccounts.unique("dir");
        data.user(d, false, "SCHOOL_DIRECTOR", "SCHOOL", school);
        director = TestAccounts.cookies(mvc, d)[0];
        String t = TestAccounts.unique("teacher");
        long teacherUser = data.user(t, false, "TEACHER", "SCHOOL", school);
        teacher = TestAccounts.cookies(mvc, t)[0];
        long staff = staffFor(teacherUser);
        jdbc.sql("update classes set homeroom_staff_id = ? where id = ?").param(staff).param(classA).update();
        String o = TestAccounts.unique("other");
        long otherUser = data.user(o, false, "TEACHER", "SCHOOL", school);
        otherTeacher = TestAccounts.cookies(mvc, o)[0];
        staffFor(otherUser);   // works at the school, teaches nothing in 7A
    }

    private long createClass(String name) {
        jdbc.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 7, ?)")
                .param(school).param(year).param(name).update();
        return jdbc.sql("select id from classes where school_id = ? and name = ?").param(school).param(name)
                .query(Long.class).single();
    }

    private long enroll(long classId, String nameKh) {
        String code = TestAccounts.unique("TMP-AT");
        jdbc.sql("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values (?, ?, ?, 'F', "
                + "date '2014-01-01')").param(code).param(school).param(nameKh).update();
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) select id, ?, ?, ? from students "
                + "where student_code = ?").param(classId).param(school).param(today.minusDays(200)).param(code).update();
        return jdbc.sql("select e.id from enrollments e join students s on s.id = e.student_id where s.student_code = ?")
                .param(code).query(Long.class).single();
    }

    private long staffFor(long userId) {
        String code = TestAccounts.unique("ST");
        jdbc.sql("insert into staff (registered_school_id, staff_code, name_kh, user_id) values (?, ?, 'គ្រូ', ?)")
                .param(school).param(code).param(userId).update();
        long id = jdbc.sql("select id from staff where staff_code = ?").param(code).query(Long.class).single();
        jdbc.sql("insert into school_staff (school_id, staff_id, position, start_date) values (?, ?, 'TEACHER', ?)")
                .param(school).param(id).param(today.minusDays(300)).update();
        return id;
    }

    private ResultActions save(Cookie who, long classId, LocalDate date, String body) throws Exception {
        return mvc.perform(json(put("/api/v1/classes/" + classId + "/attendance").param("date", date.toString()), who,
                body));
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Cookie who, String body) {
        return request.with(csrf()).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String marks(String... statusPerStudent) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < statusPerStudent.length; i++) {
            if (statusPerStudent[i] == null) {
                continue;
            }
            if (sb.length() > 1) {
                sb.append(',');
            }
            sb.append("{\"enrollmentId\":").append(enrollmentsA.get(i)).append(",\"status\":\"")
                    .append(statusPerStudent[i]).append("\"}");
        }
        return sb.append(']').toString();
    }

    private long auditCorrections() {
        return jdbc.sql("select count(*) from audit_logs where table_name = 'attendance_sessions' and school_id = ?")
                .param(school).query(Long.class).single();
    }

    @Test
    void homeroomTeacherTakesAndCorrectsAttendance() throws Exception {
        LocalDate day = schoolDayOnOrBefore(today);
        String url = "/api/v1/classes/" + classA + "/attendance";
        mvc.perform(get(url).param("date", day.toString()).cookie(teacher))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taken").value(false))
                .andExpect(jsonPath("$.editable").value(true))
                .andExpect(jsonPath("$.schoolDay").value(true))
                .andExpect(jsonPath("$.students", hasSize(3)))
                .andExpect(jsonPath("$.students[0].status").value("PRESENT"))
                .andExpect(jsonPath("$.totals.present").value(3));

        // first save: only the late / absent students are sent
        save(teacher, classA, day, "{\"absences\":" + marks("LATE", "ABSENT_PERMISSION", null) + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taken").value(true))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.totals.late").value(1))
                .andExpect(jsonPath("$.totals.absentPermission").value(1))
                .andExpect(jsonPath("$.totals.present").value(1));
        assertThat(auditCorrections()).isZero();   // BR-025: the first entry is not a correction

        // a second save must carry the version it read
        save(teacher, classA, day, "{\"absences\":[]}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        save(teacher, classA, day, "{\"version\":0,\"absences\":" + marks(null, "ABSENT_NO_PERMISSION", null) + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.totals.late").value(0))
                .andExpect(jsonPath("$.totals.absentNoPermission").value(1));
        assertThat(auditCorrections()).isEqualTo(1);
        // saving the same list again changes nothing and is not audited
        save(teacher, classA, day, "{\"version\":1,\"absences\":" + marks(null, "ABSENT_NO_PERMISSION", null) + "}")
                .andExpect(status().isOk());
        assertThat(auditCorrections()).isEqualTo(1);
        assertThat(jdbc.sql("select count(*) from attendance_records where attendance_session_id = "
                + "(select id from attendance_sessions where class_id = ?)").param(classA).query(Long.class).single())
                .isEqualTo(1);
    }

    @Test
    void rulesForDatesAssignmentsAndStudents() throws Exception {
        LocalDate day = schoolDayOnOrBefore(today);
        String empty = "{\"absences\":[]}";
        // BR-023: a teacher of the school who does not teach 7A
        save(otherTeacher, classA, day, empty)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_ASSIGNED_TO_CLASS"));
        mvc.perform(get("/api/v1/classes/" + classA + "/attendance").param("date", day.toString()).cookie(otherTeacher))
                .andExpect(jsonPath("$.editable").value(false))
                .andExpect(jsonPath("$.notEditable").value("NOT_ASSIGNED_TO_CLASS"));
        // BR-024: no future dates, nothing outside the academic year
        save(teacher, classA, today.plusDays(1), empty)
                .andExpect(jsonPath("$.code").value("ATTENDANCE_DATE_IN_FUTURE"));
        save(director, classA, today.minusDays(250), empty)
                .andExpect(jsonPath("$.code").value("ATTENDANCE_OUTSIDE_YEAR"));
        // PM 2026-12-07: no attendance on Sunday
        LocalDate sunday = today.minusDays((today.getDayOfWeek().getValue()) % 7);
        save(director, classA, sunday, empty)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_SCHOOL_DAY"));
        // BR-025 / AMB-001: teachers only 3 days back, the director any date of the year
        LocalDate old = schoolDayOnOrBefore(today.minusDays(6));
        save(teacher, classA, old, empty)
                .andExpect(jsonPath("$.code").value("ATTENDANCE_TOO_OLD"))
                .andExpect(jsonPath("$.detail").value(
                        "Attendance can only be changed within 3 days. Please ask the school director."));
        save(director, classA, old, empty).andExpect(status().isOk());
        // BR-026: only students of this class on that date
        save(teacher, classA, day, "{\"absences\":[{\"enrollmentId\":" + enrollmentB + ",\"status\":\"LATE\"}]}")
                .andExpect(jsonPath("$.code").value("STUDENT_NOT_IN_CLASS"))
                .andExpect(jsonPath("$.detail").value("បុប្ផា was not in this class on " + day + "."));
        save(teacher, classA, day, "{\"absences\":[{\"enrollmentId\":" + enrollmentsA.get(0) + ",\"status\":\"SICK\"}]}")
                .andExpect(jsonPath("$.errors[0].field").value("absences[0].status"));
        save(teacher, classA, day, "{\"absences\":[{\"enrollmentId\":" + enrollmentsA.get(0) + ",\"status\":\"LATE\"},"
                + "{\"enrollmentId\":" + enrollmentsA.get(0) + ",\"status\":\"LATE\"}]}")
                .andExpect(jsonPath("$.errors[0].field").value("absences[1].enrollmentId"));
        // a student who dropped out before the date is not on the sheet
        jdbc.sql("update enrollments set status = 'DROPPED_OUT', left_on = ?, leave_reason = 'moved' where id = ?")
                .param(day.minusDays(1)).param(enrollmentsA.get(2)).update();
        mvc.perform(get("/api/v1/classes/" + classA + "/attendance").param("date", day.toString()).cookie(teacher))
                .andExpect(jsonPath("$.students", hasSize(2)));
        // another school sees nothing
        long otherSchool = data.school(data.district());
        String d2 = TestAccounts.unique("dir2");
        data.user(d2, false, "SCHOOL_DIRECTOR", "SCHOOL", otherSchool);
        Cookie directorB = TestAccounts.cookies(mvc, d2)[0];
        mvc.perform(get("/api/v1/classes/" + classA + "/attendance").param("date", day.toString()).cookie(directorB))
                .andExpect(status().isNotFound());
        save(directorB, classA, day, empty).andExpect(status().isNotFound());
    }

    @Test
    void dailyStatusStudentHistoryAndMonthlyTotals() throws Exception {
        LocalDate day = schoolDayOnOrBefore(today);
        save(teacher, classA, day, "{\"absences\":" + marks("LATE", "ABSENT_NO_PERMISSION", null) + "}")
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/schools/" + school + "/attendance/daily").param("date", day.toString()).cookie(director))
                .andExpect(jsonPath("$.classes", hasSize(2)))
                .andExpect(jsonPath("$.taken").value(1))
                .andExpect(jsonPath("$.notTaken").value(1))
                .andExpect(jsonPath("$.absent").value(1))
                .andExpect(jsonPath("$.late").value(1))
                .andExpect(jsonPath("$.classes[0].className").value("7A"))
                .andExpect(jsonPath("$.classes[0].students").value(3))
                .andExpect(jsonPath("$.classes[1].taken").value(false));

        mvc.perform(get("/api/v1/students/" + studentA0 + "/attendance").param("from", day.minusDays(30).toString())
                        .param("to", day.toString()).cookie(director))
                .andExpect(jsonPath("$.marks", hasSize(1)))
                .andExpect(jsonPath("$.marks[0].status").value("LATE"))
                .andExpect(jsonPath("$.marks[0].className").value("7A"))
                .andExpect(jsonPath("$.late").value(1));
        mvc.perform(get("/api/v1/students/" + studentA0 + "/attendance").param("from", day.minusDays(400).toString())
                        .param("to", day.toString()).cookie(director))
                .andExpect(jsonPath("$.errors[0].field").value("to"));

        String body = mvc.perform(get("/api/v1/classes/" + classA + "/attendance/summary")
                        .param("month", day.toString().substring(0, 7)).cookie(teacher))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.daysTaken").value(1))
                .andExpect(jsonPath("$.students", hasSize(3)))
                .andReturn().getResponse().getContentAsString();
        assertThat((Integer) JsonPath.read(body, "$.schoolDays")).isPositive();
        List<Integer> late = JsonPath.read(body, "$.students[*].late");
        List<Integer> without = JsonPath.read(body, "$.students[*].absentNoPermission");
        assertThat(late.stream().mapToInt(Integer::intValue).sum()).isEqualTo(1);
        assertThat(without.stream().mapToInt(Integer::intValue).sum()).isEqualTo(1);
    }

    @Test
    void schoolWeekAndHolidaysAreNationalSettings() throws Exception {
        String sa = TestAccounts.unique("sa");
        data.user(sa, false, "SUPER_ADMIN", "SYSTEM", null);
        Cookie admin = TestAccounts.cookies(mvc, sa)[0];
        mvc.perform(get("/api/v1/school-days").cookie(teacher))
                .andExpect(jsonPath("$.weekDays", hasSize(6)))
                .andExpect(jsonPath("$.weekDays[5]").value(6));
        // only nationwide roles change them
        mvc.perform(json(put("/api/v1/school-days/week"), director, "{\"weekDays\":[1,2,3,4,5]}"))
                .andExpect(status().isForbidden());
        mvc.perform(json(put("/api/v1/school-days/week"), admin, "{\"weekDays\":[0,9]}"))
                .andExpect(jsonPath("$.errors[0].field").value("weekDays"));

        // a holiday on a school day stops attendance for that date
        LocalDate day = schoolDayOnOrBefore(today);
        String added = mvc.perform(json(post("/api/v1/holidays"), admin, "{\"date\":\"" + day
                        + "\",\"nameKh\":\"ថ្ងៃបុណ្យ\",\"nameEn\":\"Test holiday\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        try {
            mvc.perform(json(post("/api/v1/holidays"), admin, "{\"date\":\"" + day
                            + "\",\"nameKh\":\"x\",\"nameEn\":\"x\"}"))
                    .andExpect(jsonPath("$.code").value("DUPLICATE_CODE"));
            save(director, classA, day, "{\"absences\":[]}")
                    .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_SCHOOL_DAY"));
            mvc.perform(get("/api/v1/classes/" + classA + "/attendance").param("date", day.toString()).cookie(teacher))
                    .andExpect(jsonPath("$.schoolDay").value(false));
        } finally {
            List<String> ids = JsonPath.read(added, "$.holidays[?(@.date == '" + day + "')].id");
            mvc.perform(delete("/api/v1/holidays/" + ids.get(0)).with(csrf()).cookie(admin))
                    .andExpect(status().isOk());
        }
        save(director, classA, day, "{\"absences\":[]}").andExpect(status().isOk());

        // the week is a setting (restored afterwards)
        try {
            mvc.perform(json(put("/api/v1/school-days/week"), admin, "{\"weekDays\":[1,2,3,4,5]}"))
                    .andExpect(jsonPath("$.weekDays", hasSize(5)));
        } finally {
            mvc.perform(json(put("/api/v1/school-days/week"), admin, "{\"weekDays\":[1,2,3,4,5,6]}"))
                    .andExpect(jsonPath("$.weekDays", hasSize(6)));
        }
    }
}
