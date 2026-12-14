package kh.sms.people;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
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
 * 학생·보호자 API 통합·보안 테스트.
 * Students and guardians: temporary codes, duplicate warning, sensitive fields, scope (S2-T08).
 */
// req: FR-STU-001/002/004/005/008, BR-001/003/005/009/053, API-STU-01, API-STU-03..09, ADR-004 §2.1
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StudentApiIntegrationTest {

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
        schoolA = data.school(data.district());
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

    private String student(String nameKh, String extra) {
        return "{\"schoolId\":" + schoolA + ",\"nameKh\":\"" + nameKh + "\",\"nameLatin\":\"Chan Dara\","
                + "\"gender\":\"M\",\"dateOfBirth\":\"2014-03-02\"" + extra + "}";
    }

    private String create(String json) throws Exception {
        String body = send(post("/api/v1/students"), directorA, json).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    @Test
    void temporaryCodeDuplicateWarningAndOfficialCode() throws Exception {
        String name = TestAccounts.unique("ចាន់");
        String body = send(post("/api/v1/students"), directorA, student(name, ""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.studentCode", startsWith("TMP-")))
                .andExpect(jsonPath("$.temporary").value(true))
                .andExpect(jsonPath("$.version").value(0))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        String tmp = JsonPath.read(body, "$.studentCode");

        // same name + date of birth → warning with the existing code, unless confirmed
        send(post("/api/v1/students"), directorA, student(name, ""))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POSSIBLE_DUPLICATE_STUDENT"))
                .andExpect(jsonPath("$.detail").value("A student with the same name and date of birth already exists ("
                        + tmp + "). Please check before creating a new one."));
        create(student(name, ",\"confirmDuplicate\":true"));

        mvc.perform(get("/api/v1/schools/" + schoolA + "/students").param("temporaryOnly", "true").cookie(directorA))
                .andExpect(jsonPath("$.items", hasSize(2)));
        mvc.perform(get("/api/v1/schools/" + schoolA + "/students").param("q", tmp).cookie(directorA))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].classId").doesNotExist());
        mvc.perform(get("/api/v1/schools/" + schoolA + "/students").param("q", "chan").param("gender", "M")
                        .cookie(directorA))
                .andExpect(jsonPath("$.items", hasSize(2)));

        // official code: format, never TMP-, unique, history kept
        String official = "S" + System.nanoTime() % 1_000_000_000L;
        send(patch("/api/v1/students/" + id), directorA, "{\"version\":0,\"studentCode\":\"TMP-ABCDEFGH\"}")
                .andExpect(jsonPath("$.errors[0].field").value("studentCode"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
        send(patch("/api/v1/students/" + id), directorA, "{\"version\":0,\"studentCode\":\"a b\"}")
                .andExpect(jsonPath("$.errors[0].field").value("studentCode"));
        send(patch("/api/v1/students/" + id), directorA, "{\"version\":4,\"nameLatin\":\"X\"}")
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        send(patch("/api/v1/students/" + id), directorA, "{\"version\":0,\"studentCode\":\"" + official.toLowerCase()
                + "\",\"village\":\"ភូមិ១\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.studentCode").value(official))
                .andExpect(jsonPath("$.temporary").value(false))
                .andExpect(jsonPath("$.codeChanges", hasSize(1)))
                .andExpect(jsonPath("$.codeChanges[0].oldCode").value(tmp))
                .andExpect(jsonPath("$.version").value(1));
        send(post("/api/v1/students"), directorA, student(TestAccounts.unique("x"), ",\"studentCode\":\"" + official + "\""))
                .andExpect(jsonPath("$.code").value("DUPLICATE_CODE"));
        send(post("/api/v1/students"), directorA, student(TestAccounts.unique("x"), ",\"communeId\":99999999"))
                .andExpect(jsonPath("$.errors[0].field").value("communeId"));
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'students' and record_id = ?")
                .param(Long.valueOf(id)).query(Integer.class).single()).isEqualTo(2);

        // another school sees nothing
        mvc.perform(get("/api/v1/students/" + id).cookie(directorB)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/schools/" + schoolA + "/students").cookie(directorB)).andExpect(status().isNotFound());
        send(patch("/api/v1/students/" + id), directorB, "{\"version\":1,\"nameLatin\":\"X\"}")
                .andExpect(status().isNotFound());
        send(post("/api/v1/students"), directorB, student(TestAccounts.unique("x"), ""))
                .andExpect(status().isNotFound());
    }

    @Test
    void sensitiveFieldsAreEncryptedAndNeedPermission() throws Exception {
        String id = create(student(TestAccounts.unique("ស"), ",\"sensitive\":{\"ethnicity\":\"Bunong\","
                + "\"hasDisability\":true,\"disabilityNote\":\"low vision\",\"isIdPoor\":true,\"idPoorLevel\":1,"
                + "\"idPoorNumber\":\"IDP-778899\"}"));
        // stored encrypted: the database never holds the words
        byte[] raw = jdbc.sql("select sensitive_enc from students where id = ?").param(Long.valueOf(id))
                .query(byte[].class).single();
        assertThat(new String(raw, StandardCharsets.ISO_8859_1)).doesNotContain("Bunong").doesNotContain("778899");

        mvc.perform(get("/api/v1/students/" + id).cookie(directorA))
                .andExpect(jsonPath("$.sensitiveVisible").value(true))
                .andExpect(jsonPath("$.sensitive.ethnicity").value("Bunong"))
                .andExpect(jsonPath("$.sensitive.idPoorLevel").value(1));
        assertThat(jdbc.sql("select count(*) from audit_logs where action = 'READ_SENSITIVE' and record_id = ?")
                .param(Long.valueOf(id)).query(Integer.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("select count(*) from audit_logs where record_id = ? and new_data like '%Bunong%'")
                .param(Long.valueOf(id)).query(Integer.class).single()).isZero();

        // a teacher of the school sees the student but not the class S fields, and cannot edit
        String t = TestAccounts.unique("teacher");
        data.user(t, false, "TEACHER", "SCHOOL", schoolA);
        Cookie teacher = TestAccounts.cookies(mvc, t)[0];
        mvc.perform(get("/api/v1/students/" + id).cookie(teacher))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sensitiveVisible").value(false))
                .andExpect(jsonPath("$.sensitive").doesNotExist());
        send(patch("/api/v1/students/" + id), teacher, "{\"version\":0,\"sensitive\":{\"ethnicity\":\"X\"}}")
                .andExpect(status().isForbidden());

        // clearing all fields removes the encrypted value; a bad ID Poor level is refused
        send(patch("/api/v1/students/" + id), directorA, "{\"version\":0,\"sensitive\":{\"idPoorLevel\":3}}")
                .andExpect(status().isUnprocessableContent());
        send(patch("/api/v1/students/" + id), directorA, "{\"version\":0,\"sensitive\":{}}")
                .andExpect(jsonPath("$.sensitive").doesNotExist());
        assertThat(jdbc.sql("select count(*) from students where id = ? and sensitive_enc is null")
                .param(Long.valueOf(id)).query(Integer.class).single()).isEqualTo(1);
    }

    // S5-T07: parent and student logins (API-STU-10)

    /** Puts the student in a new class of the grade in a new current year. */
    private void placeIn(String studentId, int grade) {
        String name = TestAccounts.unique("Y").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, date '2095-11-01', "
                + "date '2096-08-31')").param(name).update();
        long year = jdbc.sql("select id from academic_years where name = ?").param(name).query(Long.class).single();
        jdbc.sql("update academic_years set is_current = false where is_current").update();
        jdbc.sql("update academic_years set is_current = true where id = ?").param(year).update();
        String cls = TestAccounts.unique("C");
        jdbc.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, ?, ?)")
                .param(schoolA).param(year).param(grade).param(cls).update();
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) select ?, id, school_id, "
                + "date '2095-11-01' from classes where name = ? and academic_year_id = ?")
                .param(Long.valueOf(studentId)).param(cls).param(year).update();
    }

    @Test
    void parentAndUpperSecondaryStudentLoginsWithATemporaryPassword() throws Exception {
        String child = create(student(TestAccounts.unique("កូន"), ""));
        String body = send(post("/api/v1/students/" + child + "/guardians"), directorA, "{\"nameKh\":\"ឪពុក\","
                + "\"gender\":\"M\",\"phone\":\"012777666\",\"relationship\":\"FATHER\",\"isPrimary\":true}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String father = JsonPath.read(body, "$[0].id");

        // another school's director neither sees the guardian nor makes the login
        send(post("/api/v1/guardians/" + father + "/account"), directorB, "{}").andExpect(status().isNotFound());
        send(post("/api/v1/guardians/" + father + "/account"), directorA, "{\"username\":\"bad name!\"}")
                .andExpect(status().isUnprocessableContent());
        String parentName = TestAccounts.unique("father");
        String made = send(post("/api/v1/guardians/" + father + "/account"), directorA,
                "{\"username\":\"" + parentName + "\"}")
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.username").value(parentName))
                .andExpect(jsonPath("$.temporaryPassword").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        send(post("/api/v1/guardians/" + father + "/account"), directorA, "{}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACCOUNT_EXISTS"));
        assertThat(jdbc.sql("select count(*) from guardians where id = ? and user_id = ?").param(Long.valueOf(father))
                .param(Long.valueOf((String) JsonPath.read(made, "$.userId"))).query(Long.class).single()).isEqualTo(1);
        // first login: the temporary password must be changed before anything else
        Cookie parent = TestAccounts.login(mvc, parentName, JsonPath.read(made, "$.temporaryPassword")).getResponse()
                .getCookie(kh.sms.auth.security.SessionCookies.ACCESS);
        mvc.perform(get("/api/v1/me/children").cookie(parent)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'users' and new_data like ?")
                .param("%" + parentName + "%").query(Long.class).single()).isEqualTo(1);

        // S7-T03 (RA-5-06): the temporary password works 72 h; the school issues a new one, the old one stops
        long parentUser = Long.parseLong(JsonPath.read(made, "$.userId"));
        assertThat(jdbc.sql("select count(*) from users where id = ? and temporary_password_expires_at "
                + "between ? and ?").params(parentUser, java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(71 * 3600)),
                java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(73 * 3600))).query(Long.class).single())
                .isEqualTo(1);
        send(post("/api/v1/guardians/" + father + "/account/password-reset"), directorB, "")
                .andExpect(status().isNotFound());
        String reissued = send(post("/api/v1/guardians/" + father + "/account/password-reset"), directorA, "")
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.username").value(parentName))
                .andReturn().getResponse().getContentAsString();
        assertThat(TestAccounts.login(mvc, parentName, JsonPath.read(made, "$.temporaryPassword")).getResponse()
                .getStatus()).isEqualTo(401);
        assertThat(TestAccounts.login(mvc, parentName, JsonPath.read(reissued, "$.temporaryPassword")).getResponse()
                .getStatus()).isEqualTo(200);
        mvc.perform(get("/api/v1/me/children").cookie(parent)).andExpect(status().isUnauthorized());   // sessions ended
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'users' and action = 'RESET_PASSWORD' "
                + "and record_id = ?").param(parentUser).query(Long.class).single()).isEqualTo(1);

        // students: only with a class in grades 10-12 of the current year (AMB-004)
        String pupil = create(student(TestAccounts.unique("សិស្ស"), ""));
        send(post("/api/v1/students/" + pupil + "/account"), directorA, "{}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("STUDENT_LOGIN_NOT_ALLOWED"));
        placeIn(pupil, 9);
        send(post("/api/v1/students/" + pupil + "/account"), directorA, "{}")
                .andExpect(jsonPath("$.code").value("STUDENT_LOGIN_NOT_ALLOWED"));
        placeIn(pupil, 10);
        send(post("/api/v1/students/" + pupil + "/account"), directorB, "{}").andExpect(status().isNotFound());
        String code = jdbc.sql("select student_code from students where id = ?").param(Long.valueOf(pupil))
                .query(String.class).single();
        send(post("/api/v1/students/" + pupil + "/account"), directorA, "")
                .andExpect(status().isCreated())
                // SEC-10: the student code and 5 random characters, so usernames cannot be guessed in a row
                .andExpect(jsonPath("$.username").value(matchesPattern(java.util.regex.Pattern.quote(
                        code.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9._-]", "")) + "-[a-z2-9]{5}")));
        send(post("/api/v1/students/" + pupil + "/account"), directorA, "{}")
                .andExpect(jsonPath("$.code").value("ACCOUNT_EXISTS"));
        // a username already in use
        String other = create(student(TestAccounts.unique("ម្នាក់ទៀត"), ""));
        String g = JsonPath.read(send(post("/api/v1/students/" + other + "/guardians"), directorA,
                "{\"nameKh\":\"ម្តាយ\",\"gender\":\"F\",\"relationship\":\"MOTHER\"}").andReturn().getResponse().getContentAsString(),
                "$[0].id");
        send(post("/api/v1/guardians/" + g + "/account"), directorA, "{\"username\":\"" + parentName + "\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("USERNAME_TAKEN"));

        // S5-T13 (security review F1): a guardian with a child at another school gets a login only from someone who
        // manages both schools — school A's director cannot take over the account that opens school B's child
        long childB = jdbc.sql("select id from students where school_id = ? fetch first 1 rows only").param(schoolB)
                .query(Long.class).optional().orElseGet(() -> {
                    String codeB = TestAccounts.unique("TMP-B");
                    jdbc.sql("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values (?, ?, "
                            + "'ខ', 'F', date '2014-01-01')").param(codeB).param(schoolB).update();
                    return jdbc.sql("select id from students where student_code = ?").param(codeB).query(Long.class).single();
                });
        jdbc.sql("insert into student_guardians (student_id, guardian_id, relationship) values (?, ?, 'MOTHER')")
                .param(childB).param(Long.valueOf(g)).update();
        send(post("/api/v1/guardians/" + g + "/account"), directorA, "{}").andExpect(status().isNotFound());
        assertThat(jdbc.sql("select user_id is null from guardians where id = ?").param(Long.valueOf(g))
                .query(Boolean.class).single()).isTrue();
    }

    @Test
    void guardiansAreSharedBetweenSiblingsWithOneMainContact() throws Exception {
        String older = create(student(TestAccounts.unique("បង"), ""));
        String younger = create(student(TestAccounts.unique("ប្អូន"), ""));
        String body = send(post("/api/v1/students/" + older + "/guardians"), directorA, "{\"nameKh\":\"ម្តាយ\","
                + "\"gender\":\"F\",\"phone\":\"012999888\",\"relationship\":\"MOTHER\",\"isPrimary\":true}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].primary").value(true))
                .andReturn().getResponse().getContentAsString();
        String mother = JsonPath.read(body, "$[0].id");
        send(post("/api/v1/students/" + older + "/guardians"), directorA,
                "{\"nameKh\":\"ឪពុក\",\"relationship\":\"FATHER\",\"isPrimary\":true}")
                .andExpect(jsonPath("$.code").value("PRIMARY_GUARDIAN_EXISTS"));
        send(post("/api/v1/students/" + older + "/guardians"), directorA,
                "{\"nameKh\":\"ឪពុក\",\"relationship\":\"UNCLE\"}")
                .andExpect(jsonPath("$.errors[0].field").value("relationship"));
        send(post("/api/v1/students/" + older + "/guardians"), directorA, "{\"relationship\":\"FATHER\"}")
                .andExpect(jsonPath("$.errors[0].field").value("nameKh"));
        send(post("/api/v1/students/" + older + "/guardians"), directorA,
                "{\"nameKh\":\"ឪពុក\",\"relationship\":\"FATHER\"}")
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(mother));

        // the sibling links the same guardian
        send(post("/api/v1/students/" + younger + "/guardians"), directorA, "{\"guardianId\":" + mother
                + ",\"relationship\":\"MOTHER\",\"isPrimary\":true}")
                .andExpect(status().isCreated());
        send(post("/api/v1/students/" + younger + "/guardians"), directorA, "{\"guardianId\":" + mother
                + ",\"relationship\":\"MOTHER\"}")
                .andExpect(jsonPath("$.code").value("GUARDIAN_ALREADY_LINKED"));
        // another school can neither see nor reuse the guardian
        long otherStudent = jdbc.sql("insert into students (student_code, school_id, name_kh, gender, date_of_birth)"
                + " values (?, ?, 'x', 'F', date '2015-01-01')").param(TestAccounts.unique("TMP-B")).param(schoolB)
                .update();
        assertThat(otherStudent).isEqualTo(1);
        long otherId = jdbc.sql("select max(id) from students where school_id = ?").param(schoolB).query(Long.class)
                .single();
        send(post("/api/v1/students/" + otherId + "/guardians"), directorB, "{\"guardianId\":" + mother
                + ",\"relationship\":\"MOTHER\"}")
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/students/" + older + "/guardians").cookie(directorB)).andExpect(status().isNotFound());

        send(patch("/api/v1/guardians/" + mother), directorA, "{\"version\":9,\"phone\":\"099111222\"}")
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        send(patch("/api/v1/guardians/" + mother), directorA, "{\"version\":0,\"phone\":\"099111222\"}")
                .andExpect(jsonPath("$.phone").value("099111222"));
        send(patch("/api/v1/guardians/" + mother), directorB, "{\"version\":1,\"phone\":\"099111222\"}")
                .andExpect(status().isNotFound());
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'guardians' and new_data like '%099111222%'")
                .query(Integer.class).single()).isZero();

        mvc.perform(delete("/api/v1/students/" + older + "/guardians/" + mother).with(csrf()).cookie(directorA))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/students/" + older + "/guardians/" + mother).with(csrf()).cookie(directorA))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/students/" + younger + "/guardians").cookie(directorA))
                .andExpect(jsonPath("$", hasSize(1)));
    }
}
