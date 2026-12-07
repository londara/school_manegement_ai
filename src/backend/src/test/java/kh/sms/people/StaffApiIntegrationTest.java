package kh.sms.people;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
 * 교직원 API 통합 테스트.
 * Staff API: records, assignments with history, optional login, transfer (S2-T07).
 */
// req: FR-ADM-004, API-STF-01..06, NFR-SEC-ACCESS
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StaffApiIntegrationTest {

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
    private Cookie directorA;
    private Cookie directorB;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        data = new TestAccounts(jdbc, passwords);
        long district = data.district();
        schoolA = data.school(district);
        schoolB = data.school(data.district());
        String a = TestAccounts.unique("dirA");
        String b = TestAccounts.unique("dirB");
        data.user(a, false, "SCHOOL_DIRECTOR", "SCHOOL", schoolA);
        data.user(b, false, "SCHOOL_DIRECTOR", "SCHOOL", schoolB);
        directorA = TestAccounts.cookies(mvc, a)[0];
        directorB = TestAccounts.cookies(mvc, b)[0];
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Cookie who, String json) throws Exception {
        return mvc.perform(request.with(csrf()).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static String code() {
        return TestAccounts.unique("ST").replace(".", "");
    }

    private String createStaff(Cookie who, long school, String staffCode, String login) throws Exception {
        String body = send(post("/api/v1/staff"), who, "{\"schoolId\":" + school + ",\"position\":\"TEACHER\","
                + "\"startDate\":\"2025-11-01\",\"staffCode\":\"" + staffCode + "\",\"nameKh\":\"សុខ ដារា\","
                + "\"nameLatin\":\"Sok Dara\",\"gender\":\"F\",\"dateOfBirth\":\"1990-05-01\",\"phone\":\"012345678\""
                + (login == null ? "" : ",\"login\":{\"username\":\"" + login + "\",\"roleCode\":\"TEACHER\"}") + "}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.staff.id");
    }

    @Test
    void directorCreatesStaffWithLoginAndEditsIt() throws Exception {
        String login = TestAccounts.unique("teacher");
        String staffCode = code();
        String body = send(post("/api/v1/staff"), directorA, "{\"schoolId\":" + schoolA + ",\"position\":\"TEACHER\","
                + "\"startDate\":\"2025-11-01\",\"staffCode\":\"" + staffCode + "\",\"nameKh\":\"សុខ ដារា\","
                + "\"login\":{\"username\":\"" + login + "\",\"roleCode\":\"TEACHER\"}}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.temporaryPassword", notNullValue()))
                .andExpect(jsonPath("$.staff.userId", notNullValue()))
                .andExpect(jsonPath("$.staff.assignments", hasSize(1)))
                .andExpect(jsonPath("$.staff.assignments[0].endDate").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.staff.id");
        assertThat(jdbc.sql("select count(*) from user_roles where user_id = (select user_id from staff where id = ?)"
                + " and school_id = ?").param(Long.valueOf(id)).param(schoolA).query(Integer.class).single())
                .isEqualTo(1);

        // duplicate code, bad position, unknown role for the login
        send(post("/api/v1/staff"), directorA, "{\"schoolId\":" + schoolA + ",\"position\":\"TEACHER\","
                + "\"startDate\":\"2025-11-01\",\"staffCode\":\"" + staffCode + "\",\"nameKh\":\"x\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_CODE"));
        send(post("/api/v1/staff"), directorA, "{\"schoolId\":" + schoolA + ",\"position\":\"COOK\","
                + "\"startDate\":\"2025-11-01\",\"nameKh\":\"x\"}")
                .andExpect(jsonPath("$.errors[0].field").value("position"));
        send(post("/api/v1/staff"), directorA, "{\"schoolId\":" + schoolA + ",\"position\":\"TEACHER\","
                + "\"startDate\":\"2025-11-01\",\"nameKh\":\"x\",\"login\":{\"username\":\""
                + TestAccounts.unique("t") + "\",\"roleCode\":\"SUPER_ADMIN\"}}")
                .andExpect(status().isForbidden());

        // list, search, edit with version
        mvc.perform(get("/api/v1/schools/" + schoolA + "/staff").cookie(directorA))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].hasLogin").value(true));
        mvc.perform(get("/api/v1/schools/" + schoolA + "/staff").param("q", staffCode).cookie(directorA))
                .andExpect(jsonPath("$.items", hasSize(1)));
        mvc.perform(get("/api/v1/schools/" + schoolA + "/staff").param("q", "zz-nobody").cookie(directorA))
                .andExpect(jsonPath("$.items", hasSize(0)));
        mvc.perform(get("/api/v1/schools/" + schoolA + "/staff").param("position", "DIRECTOR").cookie(directorA))
                .andExpect(jsonPath("$.items", hasSize(0)));
        send(patch("/api/v1/staff/" + id), directorA, "{\"version\":3,\"nameLatin\":\"Sok Dara\"}")
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        send(patch("/api/v1/staff/" + id), directorA, "{\"version\":0,\"nameLatin\":\"Sok Dara\",\"phone\":\"099888777\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nameLatin").value("Sok Dara"))
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(get("/api/v1/schools/" + schoolA + "/staff").param("q", "sok").cookie(directorA))
                .andExpect(jsonPath("$.items", hasSize(1)));
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'staff' and record_id = ?")
                .param(Long.valueOf(id)).query(Integer.class).single()).isEqualTo(2);

        // other schools see nothing (404, never 403)
        mvc.perform(get("/api/v1/staff/" + id).cookie(directorB)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/schools/" + schoolA + "/staff").cookie(directorB)).andExpect(status().isNotFound());
        send(patch("/api/v1/staff/" + id), directorB, "{\"version\":1,\"nameKh\":\"x\"}")
                .andExpect(status().isNotFound());
        send(post("/api/v1/staff"), directorB, "{\"schoolId\":" + schoolA + ",\"position\":\"TEACHER\","
                + "\"startDate\":\"2025-11-01\",\"nameKh\":\"x\"}")
                .andExpect(status().isNotFound());
    }

    @Test
    void transferKeepsHistoryAndRemovesTheOldSchoolRoles() throws Exception {
        String staffCode = code();
        String login = TestAccounts.unique("mover");
        String id = createStaff(directorA, schoolA, staffCode, login);

        // the new school finds the person by staff code
        send(post("/api/v1/schools/" + schoolB + "/staff-assignments"), directorB, "{\"staffCode\":\"" + staffCode
                + "\",\"position\":\"TEACHER\",\"startDate\":\"2026-11-01\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id));
        send(post("/api/v1/schools/" + schoolB + "/staff-assignments"), directorB, "{\"staffId\":" + id
                + ",\"position\":\"TEACHER\",\"startDate\":\"2026-11-02\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STAFF_ALREADY_ASSIGNED"))
                .andExpect(jsonPath("$.detail").value("This staff member already works at this school."));
        send(post("/api/v1/schools/" + schoolB + "/staff-assignments"), directorB, "{\"staffCode\":\"NOPE-404\","
                + "\"position\":\"TEACHER\",\"startDate\":\"2026-11-01\"}")
                .andExpect(status().isNotFound());
        send(post("/api/v1/schools/" + schoolB + "/staff-assignments"), directorB,
                "{\"position\":\"TEACHER\",\"startDate\":\"2026-11-01\"}")
                .andExpect(jsonPath("$.errors[0].field").value("staffId"));
        mvc.perform(get("/api/v1/staff/" + id).cookie(directorB))
                .andExpect(jsonPath("$.assignments", hasSize(2)));

        // the old school ends its assignment: history kept, the login loses its role at school A only
        long assignmentA = jdbc.sql("select id from school_staff where staff_id = ? and school_id = ?")
                .param(Long.valueOf(id)).param(schoolA).query(Long.class).single();
        send(post("/api/v1/staff-assignments/" + assignmentA + "/end"), directorB, "{\"endDate\":\"2026-10-31\"}")
                .andExpect(status().isNotFound());
        send(post("/api/v1/staff-assignments/" + assignmentA + "/end"), directorA, "{\"endDate\":\"2020-01-01\"}")
                .andExpect(jsonPath("$.code").value("INVALID_DATE_RANGE"));
        send(post("/api/v1/staff-assignments/" + assignmentA + "/end"), directorA, "{\"endDate\":\"2026-10-31\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignments", hasSize(2)))
                .andExpect(jsonPath("$.assignments[1].endDate").value("2026-10-31"));
        send(post("/api/v1/staff-assignments/" + assignmentA + "/end"), directorA, "{\"endDate\":\"2026-10-31\"}")
                .andExpect(jsonPath("$.errors[0].field").value("endDate"));
        assertThat(jdbc.sql("select count(*) from user_roles where user_id = (select user_id from staff where id = ?)")
                .param(Long.valueOf(id)).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("select count(*) from school_staff where staff_id = ?").param(Long.valueOf(id))
                .query(Integer.class).single()).isEqualTo(2);
        mvc.perform(get("/api/v1/schools/" + schoolA + "/staff").cookie(directorA))
                .andExpect(jsonPath("$.items", hasSize(0)));
        mvc.perform(get("/api/v1/schools/" + schoolB + "/staff").cookie(directorB))
                .andExpect(jsonPath("$.items", hasSize(1)));
        // school A still sees the record through its history
        mvc.perform(get("/api/v1/staff/" + id).cookie(directorA)).andExpect(status().isOk());
    }

    @Test
    void teachersReadTheirSchoolStaffButCannotChangeIt() throws Exception {
        createStaff(directorA, schoolA, code(), null);
        String t = TestAccounts.unique("teacher");
        data.user(t, false, "TEACHER", "SCHOOL", schoolA);
        Cookie teacher = TestAccounts.cookies(mvc, t)[0];
        mvc.perform(get("/api/v1/schools/" + schoolA + "/staff").cookie(teacher))
                .andExpect(jsonPath("$.items", hasSize(1)));
        mvc.perform(get("/api/v1/schools/" + schoolB + "/staff").cookie(teacher)).andExpect(status().isNotFound());
        send(post("/api/v1/staff"), teacher, "{\"schoolId\":" + schoolA + ",\"position\":\"TEACHER\","
                + "\"startDate\":\"2025-11-01\",\"nameKh\":\"x\"}")
                .andExpect(status().isForbidden());

        // a person sees their own staff record even without STAFF_MANAGE
        String login = TestAccounts.unique("self");
        String id = createStaff(directorA, schoolA, code(), login);
        jdbc.sql("update users set must_change_password = false where username = ?").param(login).update();
        jdbc.sql("update users set password_hash = ? where username = ?").param(passwords.encode(TestAccounts.PASSWORD))
                .param(login).update();
        Cookie self = TestAccounts.cookies(mvc, login)[0];
        mvc.perform(get("/api/v1/staff/" + id).cookie(self)).andExpect(status().isOk());
    }

    @Test
    void inactiveSchoolTakesNoNewStaff() throws Exception {
        jdbc.sql("update schools set is_active = false where id = ?").param(schoolB).update();
        send(post("/api/v1/staff"), directorB, "{\"schoolId\":" + schoolB + ",\"position\":\"TEACHER\","
                + "\"startDate\":\"2025-11-01\",\"nameKh\":\"x\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SCHOOL_INACTIVE"));
        jdbc.sql("update schools set is_active = true where id = ?").param(schoolB).update();
    }
}
