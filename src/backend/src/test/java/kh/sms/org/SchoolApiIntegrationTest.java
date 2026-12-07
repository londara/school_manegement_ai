package kh.sms.org;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

/**
 * 학교·지역·기준 데이터 API 통합 테스트.
 * Schools, locations and reference data (UC-002, TC-002-01).
 */
// req: FR-ADM-001, FR-ADM-008, AMB-010, NFR-SEC-ACCESS, API-SCH-*, API-LOC-*, API-REF-01..03
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SchoolApiIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private InMemoryFastStore store;

    private TestAccounts data;
    private Cookie admin;
    private long district;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        data = new TestAccounts(jdbc, passwords);
        district = data.district();
        String sa = TestAccounts.unique("superadmin");
        data.user(sa, false, "SUPER_ADMIN", "SYSTEM", null);
        admin = TestAccounts.cookies(mvc, sa)[0];
    }

    private String createSchool(String emis) throws Exception {
        String body = mvc.perform(post("/api/v1/schools").with(csrf()).cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emisCode\":\"" + emis + "\",\"nameKh\":\"សាលាបឋមសិក្សាតេស្ត\","
                                + "\"nameEn\":\"Test Primary\",\"districtId\":" + district + ",\"levelIds\":[1,2]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.levelIds", hasSize(2)))
                .andExpect(jsonPath("$.provinceId").value("12"))
                .andExpect(jsonPath("$.version").value(0))
                .andReturn().getResponse().getContentAsString();
        return body.replaceAll(".*\"id\":\"(\\d+)\".*", "$1");
    }

    @Test
    void superAdminCreatesAndUpdatesSchoolWithAudit() throws Exception {
        String emis = TestAccounts.unique("E").replace(".", "");
        String id = createSchool(emis);
        mvc.perform(patch("/api/v1/schools/" + id).with(csrf()).cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":5,\"nameEn\":\"Renamed\"}"))
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        mvc.perform(patch("/api/v1/schools/" + id).with(csrf()).cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"nameEn\":\"Renamed\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nameEn").value("Renamed"))
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(put("/api/v1/schools/" + id + "/levels").with(csrf()).cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"levelIds\":[3]}"))
                .andExpect(jsonPath("$.levelIds[0]").value("3"));
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name in ('schools', 'school_levels')"
                + " and school_id = ?").param(Long.valueOf(id)).query(Integer.class).single()).isEqualTo(3);
    }

    @Test
    void validationAndDuplicates() throws Exception {
        String emis = TestAccounts.unique("D").replace(".", "");
        createSchool(emis);
        mvc.perform(post("/api/v1/schools").with(csrf()).cookie(admin).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emisCode\":\"" + emis + "\",\"nameKh\":\"X\",\"districtId\":" + district
                                + ",\"levelIds\":[1]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("EMIS \"" + emis + "\" is already used."));
        mvc.perform(post("/api/v1/schools").with(csrf()).cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nameKh\":\"X\",\"districtId\":999999,\"levelIds\":[1]}"))
                .andExpect(jsonPath("$.errors[0].field").value("districtId"));
        mvc.perform(post("/api/v1/schools").with(csrf()).cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nameKh\":\"X\",\"districtId\":" + district + ",\"levelIds\":[7]}"))
                .andExpect(jsonPath("$.errors[0].field").value("levelIds"));
    }

    @Test
    void onlySuperAdminManagesSchoolsAndScopeHidesOthers() throws Exception {
        long mySchool = data.school(district);
        long otherSchool = data.school(data.district());
        String d = TestAccounts.unique("director");
        data.user(d, false, "SCHOOL_DIRECTOR", "SCHOOL", mySchool);
        Cookie director = TestAccounts.cookies(mvc, d)[0];

        mvc.perform(post("/api/v1/schools").with(csrf()).cookie(director).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nameKh\":\"X\",\"districtId\":" + district + ",\"levelIds\":[1]}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/schools/" + mySchool).cookie(director)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/schools/" + otherSchool).cookie(director)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/schools").cookie(director))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(Long.toString(mySchool)));
    }

    @Test
    void provincialOfficerViewsButCannotEdit() throws Exception {
        long school = data.school(district);
        String p = TestAccounts.unique("province");
        data.user(p, false, "PROVINCE_OFFICER", "PROVINCE", 12L);
        Cookie officer = TestAccounts.cookies(mvc, p)[0];
        mvc.perform(get("/api/v1/schools/" + school).cookie(officer)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/schools").param("provinceId", "12").param("limit", "200").cookie(officer))
                .andExpect(status().isOk());
        mvc.perform(patch("/api/v1/schools/" + school).with(csrf()).cookie(officer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"nameEn\":\"No\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void keysetPagination() throws Exception {
        for (int i = 0; i < 3; i++) {
            data.school(district);
        }
        String first = mvc.perform(get("/api/v1/schools").param("districtId", Long.toString(district))
                        .param("limit", "2").cookie(admin))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.page.hasMore").value(true))
                .andReturn().getResponse().getContentAsString();
        String cursor = first.replaceAll(".*\"nextCursor\":\"([^\"]+)\".*", "$1");
        mvc.perform(get("/api/v1/schools").param("districtId", Long.toString(district)).param("limit", "2")
                        .param("cursor", cursor).cookie(admin))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.page.hasMore").value(false));
        mvc.perform(get("/api/v1/schools").param("limit", "500").cookie(admin))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void referenceDataIsCachedPrivately() throws Exception {
        mvc.perform(get("/api/v1/grades").cookie(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(12)))
                .andExpect(jsonPath("$[11].nameKh").value("ថ្នាក់ទី១២"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("private")));
        mvc.perform(get("/api/v1/education-levels").cookie(admin)).andExpect(jsonPath("$", hasSize(3)));
        mvc.perform(get("/api/v1/tracks").cookie(admin)).andExpect(jsonPath("$", hasSize(2)));
        mvc.perform(get("/api/v1/provinces").cookie(admin))
                .andExpect(jsonPath("$", hasSize(25)))
                .andExpect(jsonPath("$[11].nameEn").value("Phnom Penh"));
        mvc.perform(get("/api/v1/grades")).andExpect(status().isUnauthorized());
    }

    @Test
    void gazetteerImportIsAllOrNothing() throws Exception {
        String bad = "level,code,parent_code,name_kh,name_en\n"
                + "DISTRICT,8801,12,ខណ្ឌថ្មី,New Khan\n"
                + "COMMUNE,880101,8801,សង្កាត់ថ្មី,New Sangkat\n"
                + "COMMUNE,880102,9999,សង្កាត់ខុស,Wrong Parent\n";
        mvc.perform(post("/api/v1/locations/import").with(csrf()).cookie(admin).contentType("text/csv").content(bad))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("rows[3].parentCode"));
        assertThat(jdbc.sql("select count(*) from districts where code = '8801'").query(Integer.class).single()).isZero();

        String good = bad.substring(0, bad.lastIndexOf("COMMUNE,880102"));
        mvc.perform(post("/api/v1/locations/import").with(csrf()).cookie(admin).contentType("text/csv").content(good))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.districts").value(1))
                .andExpect(jsonPath("$.communes").value(1));
        String districtId = jdbc.sql("select id from districts where code = '8801'").query(String.class).single();
        mvc.perform(get("/api/v1/districts/" + districtId + "/communes").cookie(admin))
                .andExpect(jsonPath("$[0].code").value("880101"));
        mvc.perform(post("/api/v1/locations/import").with(csrf()).cookie(admin).contentType("text/csv")
                        .content("wrong,header\n"))
                .andExpect(jsonPath("$.errors[0].field").value("file"));
    }
}
