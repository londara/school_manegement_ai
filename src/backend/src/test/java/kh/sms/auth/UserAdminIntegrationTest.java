package kh.sms.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import kh.sms.shared.redis.InMemoryFastStore;
import kh.sms.shared.web.IdempotencyFilter;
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
import org.springframework.test.web.servlet.MvcResult;

/**
 * 사용자·역할 관리 통합 테스트: 범위·등급·감사.
 * User and role administration: scope rules, rank rules, audit (UC-002, TC-002-02/03).
 */
// req: FR-ADM-002, FR-ADM-003, FR-AUTH-007, BR-050, BR-052, NFR-SEC-ACCESS, API-USR-*, API-REF-04..06, ADR-007 #5
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UserAdminIntegrationTest {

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
    private Cookie director;
    private Cookie admin;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        data = new TestAccounts(jdbc, passwords);
        schoolA = data.school(data.district());
        schoolB = data.school(data.district());
        String d = TestAccounts.unique("director");
        data.user(d, false, "SCHOOL_DIRECTOR", "SCHOOL", schoolA);
        director = TestAccounts.cookies(mvc, d)[0];
        String sa = TestAccounts.unique("superadmin");
        data.user(sa, false, "SUPER_ADMIN", "SYSTEM", null);
        admin = TestAccounts.cookies(mvc, sa)[0];
    }

    private String json(String template, Object... args) {
        return String.format(template.replace('\'', '"'), args);
    }

    @Test
    void directorCreatesTeacherInOwnSchoolWithTemporaryPassword() throws Exception {
        String u = TestAccounts.unique("newteacher");
        MvcResult r = mvc.perform(post("/api/v1/users").with(csrf()).cookie(director)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'username':'%s','displayName':'Sok Dara','phone':'012 345 678',"
                                + "'role':{'roleCode':'TEACHER','schoolId':'%d'}}", u, schoolA)))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.user.username").value(u))
                .andExpect(jsonPath("$.user.mustChangePassword").value(true))
                .andExpect(jsonPath("$.user.roles[0].roleCode").value("TEACHER"))
                .andExpect(jsonPath("$.temporaryPassword").isNotEmpty())
                .andReturn();
        String temp = r.getResponse().getContentAsString().replaceAll(".*\"temporaryPassword\":\"([^\"]+)\".*", "$1");
        assertThat(TestAccounts.login(mvc, u, temp).getResponse().getContentAsString())
                .contains("\"mustChangePassword\":true");
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'user_roles' and school_id = ?")
                .param(schoolA).query(Integer.class).single()).isPositive();
    }

    @Test
    void directorMustGiveARoleAndOnlyInOwnSchool() throws Exception {
        mvc.perform(post("/api/v1/users").with(csrf()).cookie(director).contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'username':'%s','displayName':'X'}", TestAccounts.unique("norole"))))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("role"));
        mvc.perform(post("/api/v1/users").with(csrf()).cookie(director).contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'username':'%s','displayName':'X','role':{'roleCode':'TEACHER','schoolId':'%d'}}",
                                TestAccounts.unique("other"), schoolB)))
                .andExpect(status().isNotFound());
    }

    @Test
    void cannotGiveHigherRoleOrWrongScope() throws Exception {
        mvc.perform(post("/api/v1/users").with(csrf()).cookie(director).contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'username':'%s','displayName':'X','role':{'roleCode':'SUPER_ADMIN'}}",
                                TestAccounts.unique("evil"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        mvc.perform(post("/api/v1/users").with(csrf()).cookie(admin).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'username':'%s','displayName':'X','role':{'roleCode':'TEACHER'}}",
                                TestAccounts.unique("noscope"))))
                .andExpect(jsonPath("$.code").value("ROLE_SCOPE_MISMATCH"))
                .andExpect(jsonPath("$.detail").value("The role TEACHER must be linked to a school."));
        mvc.perform(post("/api/v1/users").with(csrf()).cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'username':'%s','displayName':'X','role':{'roleCode':'TEACHER'}}",
                                TestAccounts.unique("noscope"))))
                .andExpect(jsonPath("$.detail").value("តួនាទី TEACHER ត្រូវភ្ជាប់ជាមួយសាលា។"));
    }

    @Test
    void duplicateUsernameAndRole() throws Exception {
        String u = TestAccounts.unique("dup");
        long id = data.user(u, false, "TEACHER", "SCHOOL", schoolA);
        mvc.perform(post("/api/v1/users").with(csrf()).cookie(director).contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'username':'%s','displayName':'X','role':{'roleCode':'TEACHER','schoolId':'%d'}}",
                                u.toUpperCase(), schoolA)))
                .andExpect(jsonPath("$.code").value("USERNAME_TAKEN"));
        mvc.perform(post("/api/v1/users/" + id + "/roles").with(csrf()).cookie(director)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'roleCode':'TEACHER','schoolId':'%d'}", schoolA)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ROLE_ALREADY_ASSIGNED"));
    }

    @Test
    void usersOfOtherSchoolsAreInvisible() throws Exception {
        long other = data.user(TestAccounts.unique("otherschool"), false, "TEACHER", "SCHOOL", schoolB);
        long mine = data.user(TestAccounts.unique("myschool"), false, "TEACHER", "SCHOOL", schoolA);
        mvc.perform(get("/api/v1/users/" + other).cookie(director)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/users/" + mine).cookie(director)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/users").cookie(director))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id", hasItem(Long.toString(mine))))
                .andExpect(jsonPath("$.items[?(@.id=='" + other + "')]").isEmpty())
                .andExpect(jsonPath("$.items[0].phoneMasked").value("012 *** 678"));
        mvc.perform(get("/api/v1/users").param("schoolId", Long.toString(schoolB)).cookie(director))
                .andExpect(status().isNotFound());
    }

    @Test
    void teachersCannotManageUsers() throws Exception {
        String t = TestAccounts.unique("teacher");
        data.user(t, false, "TEACHER", "SCHOOL", schoolA);
        Cookie teacher = TestAccounts.cookies(mvc, t)[0];
        mvc.perform(get("/api/v1/users").cookie(teacher))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void updateWithVersionAndCannotDisableSelf() throws Exception {
        String u = TestAccounts.unique("edit");
        long id = data.user(u, false, "TEACHER", "SCHOOL", schoolA);
        mvc.perform(patch("/api/v1/users/" + id).with(csrf()).cookie(director).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":7,\"displayName\":\"New\"}"))
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        mvc.perform(patch("/api/v1/users/" + id).with(csrf()).cookie(director).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"displayName\":\"New\",\"isActive\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("New"))
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.version").value(1));
        assertThat(TestAccounts.login(mvc, u, TestAccounts.PASSWORD).getResponse().getContentAsString())
                .contains("ACCOUNT_DISABLED");

        long directorId = jdbc.sql("select id from users where id = (select max(user_id) from user_roles "
                + "where school_id = ? and role_id = 5)").param(schoolA).query(Long.class).single();
        mvc.perform(patch("/api/v1/users/" + directorId).with(csrf()).cookie(director)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"isActive\":false}"))
                .andExpect(jsonPath("$.code").value("CANNOT_DISABLE_SELF"));
    }

    @Test
    void resetPasswordUnlockAndForceLogout() throws Exception {
        String u = TestAccounts.unique("reset");
        long id = data.user(u, false, "TEACHER", "SCHOOL", schoolA);
        Cookie[] userCookies = TestAccounts.cookies(mvc, u);
        jdbc.sql("update users set locked_until = current_timestamp + interval '1' hour where id = ?").param(id).update();

        mvc.perform(post("/api/v1/users/" + id + "/unlock").with(csrf()).cookie(director))
                .andExpect(status().isOk()).andExpect(jsonPath("$.locked").value(false));
        mvc.perform(post("/api/v1/users/" + id + "/reset-password").with(csrf()).cookie(director))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.temporaryPassword").isNotEmpty())
                .andExpect(jsonPath("$.user.mustChangePassword").value(true));
        mvc.perform(get("/api/v1/me").cookie(userCookies[0]))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("TOKEN_EXPIRED"));
        mvc.perform(post("/api/v1/users/" + id + "/logout-all").with(csrf()).cookie(director))
                .andExpect(status().isNoContent());
    }

    // req: BR-052, release review CR-01 — a school admin cannot take over or lock out the director of their school
    @Test
    void aLowerRoleCannotManageAHigherRankedUser() throws Exception {
        String clerk = TestAccounts.unique("schooladmin");
        data.user(clerk, false, "SCHOOL_ADMIN", "SCHOOL", schoolA);
        Cookie schoolAdmin = TestAccounts.cookies(mvc, clerk)[0];
        long directorId = jdbc.sql("select max(user_id) from user_roles where school_id = ? and role_id = 5")
                .param(schoolA).query(Long.class).single();
        long directorRole = jdbc.sql("select min(id) from user_roles where user_id = ?").param(directorId)
                .query(Long.class).single();
        String before = jdbc.sql("select password_hash from users where id = ?").param(directorId)
                .query(String.class).single();

        mvc.perform(post("/api/v1/users/" + directorId + "/reset-password").with(csrf()).cookie(schoolAdmin))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"))
                .andExpect(jsonPath("$.temporaryPassword").doesNotExist());
        mvc.perform(patch("/api/v1/users/" + directorId).with(csrf()).cookie(schoolAdmin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"isActive\":false}"))
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        mvc.perform(post("/api/v1/users/" + directorId + "/unlock").with(csrf()).cookie(schoolAdmin))
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        mvc.perform(post("/api/v1/users/" + directorId + "/logout-all").with(csrf()).cookie(schoolAdmin))
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        mvc.perform(post("/api/v1/users/" + directorId + "/roles").with(csrf()).cookie(schoolAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'roleCode':'TEACHER','schoolId':'%d'}", schoolA)))
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        mvc.perform(delete("/api/v1/users/" + directorId + "/roles/" + directorRole).with(csrf()).cookie(schoolAdmin))
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        // the director is untouched: same password, still active, still director
        assertThat(jdbc.sql("select password_hash from users where id = ? and is_active").param(directorId)
                .query(String.class).single()).isEqualTo(before);
        assertThat(jdbc.sql("select count(*) from user_roles where id = ?").param(directorRole)
                .query(Integer.class).single()).isEqualTo(1);

        // the school admin still manages a teacher of the school
        long teacher = data.user(TestAccounts.unique("t"), false, "TEACHER", "SCHOOL", schoolA);
        mvc.perform(post("/api/v1/users/" + teacher + "/reset-password").with(csrf()).cookie(schoolAdmin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.temporaryPassword").isNotEmpty());

        // the director cannot reset a district officer who also teaches at the school (security audit SEC-01)
        long officer = data.user(TestAccounts.unique("officer"), false, "TEACHER", "SCHOOL", schoolA);
        long districtRole = jdbc.sql("select id from roles where code = 'DISTRICT_OFFICER'").query(Long.class).single();
        jdbc.sql("insert into user_roles (user_id, role_id, scope_type, district_id) select ?, ?, 'DISTRICT', "
                + "district_id from schools where id = ?").param(officer).param(districtRole).param(schoolA).update();
        mvc.perform(post("/api/v1/users/" + officer + "/reset-password").with(csrf()).cookie(director))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
    }

    // req: BR-052, re-review N3-02 (a higher role at another school gives no power here)
    @Test
    void aDirectorElsewhereIsStillOnlyASchoolAdminHere() throws Exception {
        String both = TestAccounts.unique("adminhere");
        long bothId = data.user(both, false, "SCHOOL_ADMIN", "SCHOOL", schoolA);
        long directorRole = jdbc.sql("select id from roles where code = 'SCHOOL_DIRECTOR'").query(Long.class).single();
        jdbc.sql("insert into user_roles (user_id, role_id, scope_type, school_id) values (?, ?, 'SCHOOL', ?)")
                .param(bothId).param(directorRole).param(schoolB).update();
        Cookie caller = TestAccounts.cookies(mvc, both)[0];

        // a peer school admin at A: equal rank at A, so no reset
        long peer = data.user(TestAccounts.unique("peer"), false, "SCHOOL_ADMIN", "SCHOOL", schoolA);
        mvc.perform(post("/api/v1/users/" + peer + "/reset-password").with(csrf()).cookie(caller))
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        // and no director role at A for anyone
        long teacher = data.user(TestAccounts.unique("teacher"), false, "TEACHER", "SCHOOL", schoolA);
        mvc.perform(post("/api/v1/users/" + teacher + "/roles").with(csrf()).cookie(caller)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'roleCode':'SCHOOL_DIRECTOR','schoolId':'%d'}", schoolA)))
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        // a teacher at A is still theirs to manage
        mvc.perform(post("/api/v1/users/" + teacher + "/reset-password").with(csrf()).cookie(caller))
                .andExpect(status().isOk());
    }

    // req: BR-052, cross-validation CX-R2-01 (the super admin is the one exception to the strict rank rule)
    @Test
    void aSuperAdminCanStillResetAnotherSuperAdminAndADirectorCannotEvenSeeThem() throws Exception {
        long other = data.user(TestAccounts.unique("superadmin"), false, "SUPER_ADMIN", "SYSTEM", null);
        mvc.perform(post("/api/v1/users/" + other + "/reset-password").with(csrf()).cookie(admin))
                .andExpect(status().isOk());
        // outside the director's scope: not even shown to exist
        mvc.perform(post("/api/v1/users/" + other + "/reset-password").with(csrf()).cookie(director))
                .andExpect(status().isNotFound());
    }

    // req: BR-052, release re-review N-02
    @Test
    void noTakeoverOfAnEqualRankOrOfSomeoneWhoAlsoWorksAtAnotherSchool() throws Exception {
        String clerk = TestAccounts.unique("schooladmin");
        data.user(clerk, false, "SCHOOL_ADMIN", "SCHOOL", schoolA);
        Cookie schoolAdmin = TestAccounts.cookies(mvc, clerk)[0];

        // another school admin of the same school: equal rank, so no reset, disable, unlock or forced logout
        long peer = data.user(TestAccounts.unique("peer"), false, "SCHOOL_ADMIN", "SCHOOL", schoolA);
        mvc.perform(post("/api/v1/users/" + peer + "/reset-password").with(csrf()).cookie(schoolAdmin))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        mvc.perform(patch("/api/v1/users/" + peer).with(csrf()).cookie(schoolAdmin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"isActive\":false}"))
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        mvc.perform(post("/api/v1/users/" + peer + "/unlock").with(csrf()).cookie(schoolAdmin))
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        mvc.perform(post("/api/v1/users/" + peer + "/logout-all").with(csrf()).cookie(schoolAdmin))
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        // the director (higher rank) still can
        mvc.perform(post("/api/v1/users/" + peer + "/reset-password").with(csrf()).cookie(director))
                .andExpect(status().isOk());

        // a teacher who also teaches at school B: school A cannot reset the whole account
        long shared = data.user(TestAccounts.unique("twoschools"), false, "TEACHER", "SCHOOL", schoolA);
        long teacherRole = jdbc.sql("select id from roles where code = 'TEACHER'").query(Long.class).single();
        jdbc.sql("insert into user_roles (user_id, role_id, scope_type, school_id) values (?, ?, 'SCHOOL', ?)")
                .param(shared).param(teacherRole).param(schoolB).update();
        String before = jdbc.sql("select password_hash from users where id = ?").param(shared)
                .query(String.class).single();
        mvc.perform(post("/api/v1/users/" + shared + "/reset-password").with(csrf()).cookie(director))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        mvc.perform(post("/api/v1/users/" + shared + "/reset-password").with(csrf()).cookie(schoolAdmin))
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        assertThat(jdbc.sql("select password_hash from users where id = ?").param(shared)
                .query(String.class).single()).isEqualTo(before);
    }

    @Test
    void removeRole() throws Exception {
        long id = data.user(TestAccounts.unique("rm"), false, "TEACHER", "SCHOOL", schoolA);
        long userRoleId = jdbc.sql("select id from user_roles where user_id = ?").param(id).query(Long.class).single();
        mvc.perform(delete("/api/v1/users/" + id + "/roles/" + userRoleId).with(csrf()).cookie(director))
                .andExpect(status().isNoContent());
        assertThat(jdbc.sql("select count(*) from user_roles where user_id = ?").param(id)
                .query(Integer.class).single()).isZero();
    }

    @Test
    void rolePermissionsCanBeChangedButNotForSuperAdmin() throws Exception {
        mvc.perform(get("/api/v1/roles").cookie(director))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.code=='TEACHER')].rank").value(30));
        mvc.perform(get("/api/v1/permissions").cookie(director)).andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/roles/1/permissions").with(csrf()).cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"permissionCodes\":[]}"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/roles/9/permissions").with(csrf()).cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"permissionCodes\":[\"NOT_A_PERMISSION\"]}"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(put("/api/v1/roles/9/permissions").with(csrf()).cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"permissionCodes\":[\"RESULT_VIEW\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.permissions[0]").value("RESULT_VIEW"));
        mvc.perform(put("/api/v1/roles/9/permissions").with(csrf()).cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"permissionCodes\":[]}"))
                .andExpect(status().isOk());
    }

    @Test
    void listFiltersAndSuperAdminRules() throws Exception {
        String u = TestAccounts.unique("filterme");
        data.user(u, false, "TEACHER", "SCHOOL", schoolA);
        mvc.perform(get("/api/v1/users").param("q", u).param("roleCode", "TEACHER").param("isActive", "true")
                        .param("schoolId", Long.toString(schoolA)).cookie(director))
                .andExpect(jsonPath("$.items[0].username").value(u));
        mvc.perform(get("/api/v1/users").param("q", u).cookie(admin))
                .andExpect(jsonPath("$.items[0].username").value(u));
        // NT-03: "_" in the search text is a letter, not "any character"
        mvc.perform(get("/api/v1/users").param("q", "__").cookie(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get("/api/v1/users/999999999").cookie(admin)).andExpect(status().isNotFound());

        // super admin gives district / province roles; unknown district is rejected
        long officer = data.user(TestAccounts.unique("officer"), false, null, null, null);
        mvc.perform(post("/api/v1/users/" + officer + "/roles").with(csrf()).cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"roleCode\":\"DISTRICT_OFFICER\",\"districtId\":\"999999\"}"))
                .andExpect(jsonPath("$.errors[0].field").value("districtId"));
        mvc.perform(post("/api/v1/users/" + officer + "/roles").with(csrf()).cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"roleCode\":\"PROVINCE_OFFICER\",\"provinceId\":\"12\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roles[0].scopeType").value("PROVINCE"));
        mvc.perform(post("/api/v1/users/" + officer + "/roles").with(csrf()).cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"roleCode\":\"PARENT\",\"schoolId\":\"1\"}"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v1/users/" + officer + "/roles").with(csrf()).cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"roleCode\":\"NO_SUCH_ROLE\"}"))
                .andExpect(jsonPath("$.errors[0].field").value("roleCode"));
        // a school-level admin cannot give district roles
        mvc.perform(post("/api/v1/users/" + officer + "/roles").with(csrf()).cookie(director)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"roleCode\":\"PARENT\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void adminsCannotChangeTheirOwnRolesOrPassword() throws Exception {
        long directorId = jdbc.sql("select max(user_id) from user_roles where school_id = ? and role_id = 5")
                .param(schoolA).query(Long.class).single();
        mvc.perform(post("/api/v1/users/" + directorId + "/roles").with(csrf()).cookie(director)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'roleCode':'TEACHER','schoolId':'%d'}", schoolA)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/users/" + directorId + "/reset-password").with(csrf()).cookie(director))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/users/" + directorId + "/roles/1").with(csrf()).cookie(director))
                .andExpect(status().isForbidden());
        long teacher = data.user(TestAccounts.unique("t"), false, "TEACHER", "SCHOOL", schoolA);
        mvc.perform(delete("/api/v1/users/" + teacher + "/roles/999999999").with(csrf()).cookie(director))
                .andExpect(status().isNotFound());
        mvc.perform(patch("/api/v1/users/" + teacher).with(csrf()).cookie(director)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"phone\":\"099 888 777\",\"email\":\"t@school.kh\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value("t@school.kh"));
        assertThat(jdbc.sql("select cast(new_data as varchar) from audit_logs where table_name = 'users' "
                        + "and record_id = ? and action = 'UPDATE'").param(teacher).query(String.class).single())
                .contains("099 *** 777").doesNotContain("888");
        // an emptied phone / email clears it ("" = no value; null = keep)
        mvc.perform(patch("/api/v1/users/" + teacher).with(csrf()).cookie(director)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1,\"phone\":\"\",\"email\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").doesNotExist())
                .andExpect(jsonPath("$.email").doesNotExist());
        assertThat(jdbc.sql("select count(*) from users where id = ? and phone is null and email is null")
                .param(teacher).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void idempotencyKeyReplaysTheFirstResult() throws Exception {
        String u = TestAccounts.unique("idem");
        String body = json("{'username':'%s','displayName':'X','role':{'roleCode':'TEACHER','schoolId':'%d'}}", u, schoolA);
        MvcResult first = mvc.perform(post("/api/v1/users").with(csrf()).cookie(director)
                        .header(IdempotencyFilter.HEADER, "key-0001-abcd").contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated()).andReturn();
        // the answer holds a temporary password: a repeat does nothing and the password is never kept (MJ-02)
        String temp = first.getResponse().getContentAsString()
                .replaceAll(".*\"temporaryPassword\":\"([^\"]+)\".*", "$1");
        long directorId = jdbc.sql("select max(user_id) from user_roles where school_id = ? and role_id = 5")
                .param(schoolA).query(Long.class).single();
        assertThat(store.get("idem:u" + directorId + ":key-0001-abcd")).get(org.assertj.core.api.InstanceOfAssertFactories.STRING)
                .contains("\"DONE\"").doesNotContain(temp)
                .doesNotContain(java.util.Base64.getEncoder().encodeToString(first.getResponse().getContentAsByteArray()));
        // N-09: a stored answer may hold phone numbers and emails, so it lives one hour, not a day
        assertThat(store.timeToLive("idem:u" + directorId + ":key-0001-abcd"))
                .isPositive().isLessThanOrEqualTo(java.time.Duration.ofHours(1));
        mvc.perform(post("/api/v1/users").with(csrf()).cookie(director)
                        .header(IdempotencyFilter.HEADER, "key-0001-abcd").contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REQUEST_ALREADY_DONE"))
                .andExpect(r -> assertThat(r.getResponse().getContentAsString()).doesNotContain(temp));
        assertThat(jdbc.sql("select count(*) from users where username = ?").param(u).query(Integer.class).single())
                .isEqualTo(1);
        // an answer without a secret is replayed as before
        long teacher = data.user(TestAccounts.unique("t"), false, "TEACHER", "SCHOOL", schoolA);
        String patchBody = "{\"version\":0,\"displayName\":\"Replayed\"}";
        MvcResult changed = mvc.perform(patch("/api/v1/users/" + teacher).with(csrf()).cookie(director)
                        .header(IdempotencyFilter.HEADER, "key-0002-abcd").contentType(MediaType.APPLICATION_JSON)
                        .content(patchBody))
                .andExpect(status().isOk()).andReturn();
        mvc.perform(patch("/api/v1/users/" + teacher).with(csrf()).cookie(director)
                        .header(IdempotencyFilter.HEADER, "key-0002-abcd").contentType(MediaType.APPLICATION_JSON)
                        .content(patchBody))
                .andExpect(status().isOk())
                .andExpect(header().string(IdempotencyFilter.REPLAYED, "true"))
                .andExpect(r -> assertThat(r.getResponse().getContentAsString())
                        .isEqualTo(changed.getResponse().getContentAsString()));
        mvc.perform(post("/api/v1/users").with(csrf()).cookie(director)
                        .header(IdempotencyFilter.HEADER, "key-0001-abcd").contentType(MediaType.APPLICATION_JSON)
                        .content(body.replace(u, u + "x")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        mvc.perform(post("/api/v1/users").with(csrf()).cookie(director)
                        .header(IdempotencyFilter.HEADER, "bad key!").contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
}
