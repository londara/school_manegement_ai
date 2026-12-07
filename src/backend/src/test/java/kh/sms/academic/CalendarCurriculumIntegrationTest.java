package kh.sms.academic;

import static org.assertj.core.api.Assertions.assertThat;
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
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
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
 * 학사 일정·교육과정 API 통합 테스트.
 * Academic calendar and curriculum API (S2-T05, S2-T06).
 */
// req: FR-ADM-005..007, BR-030, BR-037, BR-064, EXT-003, API-CAL-01..05, API-CUR-01..06
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CalendarCurriculumIntegrationTest {

    /** Each test uses its own far-future years so tests never overlap each other. */
    private static final AtomicInteger NEXT_YEAR = new AtomicInteger(2200 + ThreadLocalRandom.current().nextInt(5000));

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

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        data = new TestAccounts(jdbc, passwords);
        String sa = TestAccounts.unique("superadmin");
        data.user(sa, false, "SUPER_ADMIN", "SYSTEM", null);
        admin = TestAccounts.cookies(mvc, sa)[0];
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
            Cookie who, String json) throws Exception {
        return mvc.perform(request.with(csrf()).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String createYear(int startYear) throws Exception {
        String body = send(post("/api/v1/academic-years"), admin, "{\"name\":\"" + startYear + "-" + (startYear + 1)
                + "\",\"startDate\":\"" + startYear + "-11-01\",\"endDate\":\"" + (startYear + 1) + "-08-31\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.current").value(false))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    @Test
    void yearsSemestersAndPeriodsFollowTheRules() throws Exception {
        int y = NEXT_YEAR.getAndAdd(3);
        String year = createYear(y);
        // overlap, bad range, duplicate name
        send(post("/api/v1/academic-years"), admin, "{\"name\":\"" + (y + 1) + "-" + (y + 2) + "\",\"startDate\":\""
                + (y + 1) + "-05-01\",\"endDate\":\"" + (y + 2) + "-04-30\"}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ACADEMIC_YEAR_OVERLAP"))
                .andExpect(jsonPath("$.detail").value("These dates overlap with academic year " + y + "-" + (y + 1)
                        + "."));
        send(post("/api/v1/academic-years"), admin, "{\"name\":\"" + (y + 2) + "-" + (y + 3) + "\",\"startDate\":\""
                + (y + 2) + "-11-01\",\"endDate\":\"" + (y + 2) + "-10-01\"}")
                .andExpect(jsonPath("$.code").value("INVALID_DATE_RANGE"));
        send(post("/api/v1/academic-years"), admin, "{\"name\":\"" + y + "-" + (y + 1) + "\",\"startDate\":\""
                + (y + 2) + "-11-01\",\"endDate\":\"" + (y + 3) + "-08-31\"}")
                .andExpect(jsonPath("$.code").value("DUPLICATE_CODE"));

        // semesters: inside the year, numbers 1/2 once, no overlap
        send(post("/api/v1/academic-years/" + year + "/semesters"), admin,
                "{\"number\":1,\"startDate\":\"" + y + "-11-01\",\"endDate\":\"" + (y + 1) + "-03-31\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.semesters", hasSize(1)));
        send(post("/api/v1/academic-years/" + year + "/semesters"), admin,
                "{\"number\":1,\"startDate\":\"" + (y + 1) + "-04-01\",\"endDate\":\"" + (y + 1) + "-08-31\"}")
                .andExpect(jsonPath("$.code").value("DUPLICATE_CODE"));
        send(post("/api/v1/academic-years/" + year + "/semesters"), admin,
                "{\"number\":2,\"startDate\":\"" + (y + 1) + "-03-01\",\"endDate\":\"" + (y + 1) + "-08-31\"}")
                .andExpect(jsonPath("$.errors[0].field").value("startDate"));
        send(post("/api/v1/academic-years/" + year + "/semesters"), admin,
                "{\"number\":2,\"startDate\":\"" + (y + 1) + "-04-01\",\"endDate\":\"" + (y + 1) + "-09-30\"}")
                .andExpect(jsonPath("$.errors[0].field").value("startDate"));
        String body = send(post("/api/v1/academic-years/" + year + "/semesters"), admin,
                "{\"number\":2,\"startDate\":\"" + (y + 1) + "-04-01\",\"endDate\":\"" + (y + 1) + "-08-31\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String sem1 = JsonPath.read(body, "$.semesters[0].id");
        String sem2 = JsonPath.read(body, "$.semesters[1].id");

        // periods: monthly tests need a month, one per month; one semester exam per semester
        String periods = "/api/v1/academic-years/" + year + "/assessment-periods";
        send(post(periods), admin, "{\"semesterId\":" + sem1 + ",\"periodType\":\"MONTHLY_TEST\","
                + "\"nameKh\":\"ធ្នូ\",\"nameEn\":\"December\"}")
                .andExpect(jsonPath("$.errors[0].field").value("month"));
        send(post(periods), admin, "{\"semesterId\":" + sem1 + ",\"periodType\":\"QUIZ\","
                + "\"nameKh\":\"x\",\"nameEn\":\"x\"}")
                .andExpect(jsonPath("$.errors[0].field").value("periodType"));
        send(post(periods), admin, "{\"semesterId\":" + sem1 + ",\"periodType\":\"MONTHLY_TEST\",\"month\":12,"
                + "\"nameKh\":\"ធ្នូ\",\"nameEn\":\"December\"}")
                .andExpect(status().isCreated());
        send(post(periods), admin, "{\"semesterId\":" + sem1 + ",\"periodType\":\"MONTHLY_TEST\",\"month\":12,"
                + "\"nameKh\":\"ធ្នូ\",\"nameEn\":\"December again\"}")
                .andExpect(jsonPath("$.code").value("DUPLICATE_CODE"));
        send(post(periods), admin, "{\"semesterId\":" + sem1 + ",\"periodType\":\"SEMESTER_EXAM\",\"month\":3,"
                + "\"nameKh\":\"ប្រឡងឆមាសទី១\",\"nameEn\":\"Semester 1 exam\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.periods[1].month").doesNotExist());
        send(post(periods), admin, "{\"semesterId\":" + sem1 + ",\"periodType\":\"SEMESTER_EXAM\","
                + "\"nameKh\":\"x\",\"nameEn\":\"x\"}")
                .andExpect(jsonPath("$.code").value("DUPLICATE_CODE"));
        send(post(periods), admin, "{\"semesterId\":999999,\"periodType\":\"SEMESTER_EXAM\","
                + "\"nameKh\":\"x\",\"nameEn\":\"x\"}")
                .andExpect(jsonPath("$.errors[0].field").value("semesterId"));
        send(post(periods), admin, "{\"semesterId\":" + sem2 + ",\"periodType\":\"SEMESTER_EXAM\","
                + "\"nameKh\":\"ប្រឡងឆមាសទី២\",\"nameEn\":\"Semester 2 exam\"}")
                .andExpect(status().isCreated());

        mvc.perform(get(periods).cookie(admin))
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].month").value(12))
                .andExpect(jsonPath("$[2].semesterId").value(sem2));
        mvc.perform(get("/api/v1/academic-years/" + year + "/semesters").cookie(admin))
                .andExpect(jsonPath("$", hasSize(2)));
        mvc.perform(get("/api/v1/academic-years/999999/semesters").cookie(admin))
                .andExpect(status().isNotFound());
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name in ('academic_years', 'semesters',"
                + " 'assessment_periods') and record_id is not null").query(Integer.class).single()).isGreaterThan(5);
    }

    @Test
    void exactlyOneCurrentYear() throws Exception {
        int y = NEXT_YEAR.getAndAdd(3);
        String first = createYear(y);
        String second = createYear(y + 1);
        send(post("/api/v1/academic-years/" + first + "/set-current"), admin, "")
                .andExpect(jsonPath("$.current").value(true));
        send(post("/api/v1/academic-years/" + second + "/set-current"), admin, "")
                .andExpect(jsonPath("$.current").value(true));
        send(post("/api/v1/academic-years/" + second + "/set-current"), admin, "")
                .andExpect(jsonPath("$.current").value(true));
        assertThat(jdbc.sql("select count(*) from academic_years where is_current").query(Integer.class).single())
                .isEqualTo(1);
        mvc.perform(get("/api/v1/academic-years").param("current", "true").cookie(admin))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(second));
        mvc.perform(get("/api/v1/academic-years").cookie(admin))
                .andExpect(jsonPath("$.items[?(@.id == '" + first + "')].current").value(false));
    }

    @Test
    void schoolRolesReadButCannotChangeNationalData() throws Exception {
        long school = data.school(data.district());
        String d = TestAccounts.unique("director");
        data.user(d, false, "SCHOOL_DIRECTOR", "SCHOOL", school);
        Cookie director = TestAccounts.cookies(mvc, d)[0];
        int y = NEXT_YEAR.getAndAdd(2);
        String year = createYear(y);

        // directors hold CALENDAR_MANAGE for their school, but the calendar is national
        send(post("/api/v1/academic-years"), director, "{\"name\":\"" + (y + 1) + "-" + (y + 2)
                + "\",\"startDate\":\"" + (y + 1) + "-11-01\",\"endDate\":\"" + (y + 2) + "-08-31\"}")
                .andExpect(status().isForbidden());
        send(post("/api/v1/academic-years/" + year + "/set-current"), director, "").andExpect(status().isForbidden());
        send(post("/api/v1/subjects"), director, "{\"code\":\"XX\",\"nameKh\":\"x\",\"nameEn\":\"x\"}")
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/academic-years").cookie(director)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/subjects").cookie(director)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/academic-years/" + year + "/assessment-periods").cookie(director))
                .andExpect(status().isOk());

        // the ministry manages the curriculum but not the calendar
        String m = TestAccounts.unique("ministry");
        data.user(m, false, "MINISTRY_OFFICER", "NATIONAL", null);
        Cookie ministry = TestAccounts.cookies(mvc, m)[0];
        send(post("/api/v1/subjects"), ministry, "{\"code\":\"" + code("MIN") + "\",\"nameKh\":\"x\",\"nameEn\":\"x\"}")
                .andExpect(status().isCreated());
        send(post("/api/v1/academic-years/" + year + "/semesters"), ministry,
                "{\"number\":1,\"startDate\":\"" + y + "-11-01\",\"endDate\":\"" + (y + 1) + "-03-31\"}")
                .andExpect(status().isForbidden());
    }

    private static String code(String prefix) {
        return prefix + "_" + Integer.toHexString(ThreadLocalRandom.current().nextInt(0x100000, 0xFFFFFF))
                .toUpperCase(java.util.Locale.ROOT);
    }

    private String createSubject(String code) throws Exception {
        String body = send(post("/api/v1/subjects"), admin, "{\"code\":\"" + code.toLowerCase(java.util.Locale.ROOT)
                + "\",\"nameKh\":\"មុខវិជ្ជា\",\"nameEn\":\"Subject " + code + "\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(code))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    @Test
    void curriculumPerGradeAndTrackWithCopy() throws Exception {
        int y = NEXT_YEAR.getAndAdd(3);
        String year = createYear(y);
        String next = createYear(y + 1);
        String math = createSubject(code("MATH"));
        String khmer = createSubject(code("KHM"));
        String physics = createSubject(code("PHY"));
        send(post("/api/v1/subjects"), admin, "{\"code\":\"" + jdbc.sql("select code from subjects where id = ?")
                .param(Long.valueOf(math)).query(String.class).single() + "\",\"nameKh\":\"x\",\"nameEn\":\"x\"}")
                .andExpect(jsonPath("$.code").value("DUPLICATE_CODE"));

        String grade7 = "/api/v1/curriculum-subjects?academicYearId=" + year + "&gradeId=7";
        send(put(grade7), admin, "{\"items\":[{\"subjectId\":" + math + ",\"maxScore\":100,\"coefficient\":2},"
                + "{\"subjectId\":" + khmer + ",\"maxScore\":50}]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].subjectId").value(math))
                .andExpect(jsonPath("$.items[0].coefficient").value(2))
                .andExpect(jsonPath("$.items[1].coefficient").value(1))
                .andExpect(jsonPath("$.items[1].countedInAverage").value(true));
        // the same subject twice, a bad score, an inactive or unknown subject
        send(put(grade7), admin, "{\"items\":[{\"subjectId\":" + math + ",\"maxScore\":10},{\"subjectId\":" + math
                + ",\"maxScore\":10}]}")
                .andExpect(jsonPath("$.errors[0].field").value("items[1].subjectId"));
        send(put(grade7), admin, "{\"items\":[{\"subjectId\":" + math + ",\"maxScore\":0}]}")
                .andExpect(status().isUnprocessableContent());
        send(put(grade7), admin, "{\"items\":[{\"subjectId\":999999,\"maxScore\":10}]}")
                .andExpect(jsonPath("$.errors[0].field").value("items[0].subjectId"));

        // EXT-003: grades 10–12 need a track, other grades must not have one
        send(put("/api/v1/curriculum-subjects?academicYearId=" + year + "&gradeId=11"), admin,
                "{\"items\":[{\"subjectId\":" + physics + ",\"maxScore\":100}]}")
                .andExpect(jsonPath("$.errors[0].field").value("trackId"))
                .andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));
        send(put(grade7 + "&trackId=1"), admin, "{\"items\":[]}")
                .andExpect(jsonPath("$.errors[0].field").value("trackId"));
        send(put("/api/v1/curriculum-subjects?academicYearId=" + year + "&gradeId=11&trackId=9"), admin,
                "{\"items\":[]}")
                .andExpect(jsonPath("$.errors[0].field").value("trackId"));
        send(put("/api/v1/curriculum-subjects?academicYearId=" + year + "&gradeId=13"), admin, "{\"items\":[]}")
                .andExpect(jsonPath("$.errors[0].field").value("gradeId"));
        String science = "/api/v1/curriculum-subjects?academicYearId=" + year + "&gradeId=11&trackId=1";
        send(put(science), admin, "{\"items\":[{\"subjectId\":" + physics + ",\"maxScore\":100,\"sortOrder\":5},"
                + "{\"subjectId\":" + math + ",\"maxScore\":100,\"sortOrder\":1,\"countedInAverage\":false}]}")
                .andExpect(jsonPath("$.items[0].subjectId").value(math))
                .andExpect(jsonPath("$.trackId").value("1"));
        mvc.perform(get(science).cookie(admin)).andExpect(jsonPath("$.items", hasSize(2)));
        mvc.perform(get("/api/v1/curriculum-subjects?academicYearId=" + year + "&gradeId=11&trackId=2").cookie(admin))
                .andExpect(jsonPath("$.items", hasSize(0)));

        // an inactive subject cannot be added; replacing with fewer subjects removes the rest
        String version = JsonPath.read(mvc.perform(get("/api/v1/subjects").cookie(admin)).andReturn().getResponse()
                .getContentAsString(), "$.items[?(@.id == '" + khmer + "')].version").toString();
        send(patch("/api/v1/subjects/" + khmer), admin, "{\"version\":99,\"isActive\":false}")
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        send(patch("/api/v1/subjects/" + khmer), admin, "{\"version\":" + version.replaceAll("\\D", "")
                + ",\"isActive\":false,\"nameEn\":\"Khmer\"}")
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.nameEn").value("Khmer"));
        send(put(grade7), admin, "{\"items\":[{\"subjectId\":" + khmer + ",\"maxScore\":50}]}")
                .andExpect(jsonPath("$.errors[0].field").value("items[0].subjectId"));

        // copy to the next year; running it again copies nothing
        send(post("/api/v1/curriculum-subjects/copy"), admin, "{\"fromYearId\":" + year + ",\"toYearId\":" + next + "}")
                .andExpect(jsonPath("$.curriculumRows").value(4));
        send(post("/api/v1/curriculum-subjects/copy"), admin, "{\"fromYearId\":" + year + ",\"toYearId\":" + next + "}")
                .andExpect(jsonPath("$.curriculumRows").value(0));
        send(post("/api/v1/curriculum-subjects/copy"), admin, "{\"fromYearId\":" + year + ",\"toYearId\":" + year + "}")
                .andExpect(jsonPath("$.errors[0].field").value("toYearId"));
        mvc.perform(get("/api/v1/curriculum-subjects?academicYearId=" + next + "&gradeId=7").cookie(admin))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].maxScore").value(100));
        send(put(grade7), admin, "{\"items\":[{\"subjectId\":" + math + ",\"maxScore\":80}]}")
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].maxScore").value(80));
    }

    @Test
    void mentionBandsMustCoverZeroToHundred() throws Exception {
        int y = NEXT_YEAR.getAndAdd(3);
        String year = createYear(y);
        String url = "/api/v1/mention-rules?academicYearId=" + year + "&levelId=2";
        String ok = "{\"items\":["
                + band(90, 100, "A", true) + "," + band(0, 50, "F", false) + "," + band(50, 65, "D", true) + ","
                + band(65, 80, "C", true) + "," + band(80, 90, "B", true) + "]}";
        send(put(url), admin, ok)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(5)))
                .andExpect(jsonPath("$.items[0].letterGrade").value("F"))
                .andExpect(jsonPath("$.items[4].maxPercent").value(100));
        // gap (50–60 missing), overlap, not from 0, not to 100, empty band
        for (String bad : new String[] {
            "{\"items\":[" + band(0, 50, "F", false) + "," + band(60, 100, "A", true) + "]}",
            "{\"items\":[" + band(0, 55, "F", false) + "," + band(50, 100, "A", true) + "]}",
            "{\"items\":[" + band(10, 100, "A", true) + "]}",
            "{\"items\":[" + band(0, 99, "A", true) + "]}",
            "{\"items\":[" + band(0, 0, "F", false) + "," + band(0, 100, "A", true) + "]}",
            "{\"items\":[]}"}) {
            send(put(url), admin, bad)
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("MENTION_BANDS_INVALID"))
                    .andExpect(jsonPath("$.detail").value("Mention bands must cover 0–100% with no gaps or overlaps."));
        }
        mvc.perform(get(url).cookie(admin)).andExpect(jsonPath("$.items", hasSize(5)));
        send(put("/api/v1/mention-rules?academicYearId=" + year + "&levelId=9"), admin, ok)
                .andExpect(jsonPath("$.errors[0].field").value("levelId"));

        // bands are copied with the year when the target level has none
        String next = createYear(y + 1);
        send(post("/api/v1/curriculum-subjects/copy"), admin, "{\"fromYearId\":" + year + ",\"toYearId\":" + next + "}")
                .andExpect(jsonPath("$.mentionRows").value(5));
        mvc.perform(get("/api/v1/mention-rules?academicYearId=" + next + "&levelId=2").cookie(admin))
                .andExpect(jsonPath("$.items", hasSize(5)));
    }

    private static String band(int min, int max, String letter, boolean passing) {
        return "{\"minPercent\":" + min + ",\"maxPercent\":" + max + ",\"mentionKh\":\"និទ្ទេស\",\"mentionEn\":\""
                + letter + "\",\"letterGrade\":\"" + letter + "\",\"isPassing\":" + passing + "}";
    }
}
