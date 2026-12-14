package kh.sms.report;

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
import java.time.Instant;
import java.time.LocalDate;
import java.time.Duration;
import kh.sms.jobs.JobQueue;
import kh.sms.jobs.JobWorker;
import kh.sms.report.application.NightlyRefreshScheduler;
import kh.sms.report.application.ReportRefreshJob;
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
 * 대시보드와 보고서: 손으로 센 값과 같은지, 관할 지역만, dataAsOf, 전학은 한 번만 센다.
 * Dashboards and reports: the numbers match a hand count on fixed data, an officer sees only their area,
 * {@code dataAsOf} is present, and a transfer does not count a student twice.
 */
// req: S7-T07, API-RPT-01..05, API-RPT-07, BR-060, BR-061, FR-RPT-005
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReportIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private InMemoryFastStore store;
    @Autowired
    private JobWorker worker;
    @Autowired
    private JobQueue jobs;
    @Autowired
    private NightlyRefreshScheduler scheduler;

    private TestAccounts data;
    private long district;
    private long otherDistrict;
    private long schoolA;
    private long schoolB;
    private long yearId;
    private Cookie directorA;
    private Cookie directorB;
    private Cookie officer;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        data = new TestAccounts(jdbc, passwords);
        district = data.district();
        otherDistrict = data.district();
        schoolA = data.school(district);
        schoolB = data.school(district);
        data.school(otherDistrict);
        LocalDate today = LocalDate.now();
        String year = TestAccounts.unique("R").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .params(year, today.minusDays(100), today.plusDays(200)).update();
        yearId = jdbc.sql("select id from academic_years where name = ?").param(year).query(Long.class).single();
        directorA = login("SCHOOL_DIRECTOR", "SCHOOL", schoolA);
        directorB = login("SCHOOL_DIRECTOR", "SCHOOL", schoolB);
        officer = login("DISTRICT_OFFICER", "DISTRICT", district);
    }

    private Cookie login(String role, String scope, Long id) throws Exception {
        String n = TestAccounts.unique("rpt." + role.toLowerCase());
        data.user(n, false, role, scope, id);
        return TestAccounts.cookies(mvc, n)[0];
    }

    private long createClass(long school, int grade, String name) {
        jdbc.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, ?, ?)")
                .params(school, yearId, grade, name).update();
        return jdbc.sql("select id from classes where school_id = ? and name = ? and academic_year_id = ?")
                .params(school, name, yearId).query(Long.class).single();
    }

    private long student(String gender, long classId, String status, boolean repeater) {
        String code = TestAccounts.unique("RPT").toUpperCase();
        jdbc.sql("insert into students (student_code, school_id, name_kh, name_latin, gender, date_of_birth) "
                + "values (?, ?, 'សិស្ស', 'Student', ?, date '2012-01-01')").params(code, schoolA, gender).update();
        long id = jdbc.sql("select id from students where student_code = ?").param(code).query(Long.class).single();
        boolean dropped = "DROPPED_OUT".equals(status);
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on, status, is_repeater, left_on, "
                + "leave_reason) values (?, ?, ?, ?, ?, ?, ?, ?)")
                .params(id, classId, schoolA, LocalDate.now().minusDays(90), status, repeater,
                        dropped ? LocalDate.now().minusDays(10) : null, dropped ? "Works on the farm" : null)
                .update();
        return id;
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Cookie who, String body) throws Exception {
        return mvc.perform(request.with(csrf()).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void refresh() {
        jobs.enqueueAt(ReportRefreshJob.TYPE, null, new ReportRefreshJob.Payload(yearId), null);
        worker.runPending();
    }

    @Test
    void theNumbersMatchAHandCountAndATransferCountsOnce() throws Exception {
        long class7A = createClass(schoolA, 7, "7A");
        long class8A = createClass(schoolA, 8, "8A");
        long class8B = createClass(schoolB, 8, "8B");
        // grade 7 at A: an ID Poor girl, a repeating boy with a disability, a girl who dropped out
        long poorGirl = student("F", class7A, "ACTIVE", false);
        long boy = student("M", class7A, "ACTIVE", true);
        student("F", class7A, "DROPPED_OUT", false);
        long moving = student("M", class8A, "ACTIVE", false);
        send(patch("/api/v1/students/" + poorGirl), directorA,
                "{\"version\":0,\"sensitive\":{\"isIdPoor\":true,\"idPoorLevel\":1}}").andExpect(status().isOk());
        send(patch("/api/v1/students/" + boy), directorA,
                "{\"version\":0,\"sensitive\":{\"hasDisability\":true}}").andExpect(status().isOk());
        // grade 8: the boy moves from A to B
        String transfer = JsonPath.read(send(post("/api/v1/transfers"), directorA, "{\"studentId\":" + moving
                + ",\"toSchoolId\":" + schoolB + ",\"transferType\":\"MID_YEAR\",\"reason\":\"Moved\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        send(post("/api/v1/transfers/" + transfer + "/accept"), directorB, "{\"version\":0,\"classId\":" + class8B
                + "}").andExpect(status().isOk());

        refresh();

        // the district dashboard: one row per school, totals count the moving boy once (at B)
        String d = "/api/v1/districts/" + district + "/dashboard";
        mvc.perform(get(d).param("academicYearId", String.valueOf(yearId)).cookie(officer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value("DISTRICT"))
                .andExpect(jsonPath("$.dataAsOf", notNullValue()))
                .andExpect(jsonPath("$.rows", hasSize(2)))
                .andExpect(jsonPath("$.totals.studentsTotal").value(3))
                .andExpect(jsonPath("$.totals.studentsFemale").value(1))
                .andExpect(jsonPath("$.totals.transferredIn").value(1))
                .andExpect(jsonPath("$.totals.transferredOut").value(1))
                .andExpect(jsonPath("$.totals.classes").value(3));
        // the enrollment report for A, by grade (hand count)
        String a = "$.items[0].grades[?(@.gradeId == %d)]";
        mvc.perform(get("/api/v1/reports/enrollment").param("scope", "SCHOOL").param("id", String.valueOf(schoolA))
                        .param("academicYearId", String.valueOf(yearId)).cookie(directorA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath(a.formatted(7) + ".totals.studentsTotal").value(2))
                .andExpect(jsonPath(a.formatted(7) + ".totals.studentsFemale").value(1))
                .andExpect(jsonPath(a.formatted(7) + ".totals.repeatersTotal").value(1))
                .andExpect(jsonPath(a.formatted(7) + ".totals.repeatersFemale").value(0))
                .andExpect(jsonPath(a.formatted(7) + ".totals.dropoutsTotal").value(1))
                .andExpect(jsonPath(a.formatted(7) + ".totals.dropoutsFemale").value(1))
                .andExpect(jsonPath(a.formatted(7) + ".totals.idPoorTotal").value(1))
                .andExpect(jsonPath(a.formatted(7) + ".totals.idPoorFemale").value(1))
                .andExpect(jsonPath(a.formatted(7) + ".totals.disabilityTotal").value(1))
                .andExpect(jsonPath(a.formatted(7) + ".totals.disabilityFemale").value(0))
                .andExpect(jsonPath(a.formatted(8) + ".totals.studentsTotal").value(0))
                .andExpect(jsonPath(a.formatted(8) + ".totals.transferredOut").value(1))
                .andExpect(jsonPath("$.items[0].dataAsOf", notNullValue()));
        // paging by school; the dropout report lists only A
        String first = mvc.perform(get("/api/v1/reports/enrollment").param("scope", "DISTRICT")
                        .param("id", String.valueOf(district)).param("academicYearId", String.valueOf(yearId))
                        .param("limit", "1").cookie(officer))
                .andExpect(jsonPath("$.items", hasSize(1))).andExpect(jsonPath("$.page.hasMore").value(true))
                .andReturn().getResponse().getContentAsString();
        mvc.perform(get("/api/v1/reports/enrollment").param("scope", "DISTRICT").param("id", String.valueOf(district))
                        .param("academicYearId", String.valueOf(yearId)).param("limit", "1")
                        .param("cursor", (String) JsonPath.read(first, "$.page.nextCursor")).cookie(officer))
                .andExpect(jsonPath("$.items", hasSize(1))).andExpect(jsonPath("$.page.hasMore").value(false))
                .andExpect(jsonPath("$.items[0].schoolId").value(String.valueOf(schoolB)));
        mvc.perform(get("/api/v1/reports/dropouts").param("scope", "DISTRICT").param("id", String.valueOf(district))
                        .param("academicYearId", String.valueOf(yearId)).cookie(officer))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].schoolId").value(String.valueOf(schoolA)))
                .andExpect(jsonPath("$.items[0].grades", hasSize(1)));

        // the refresh is safe to run again: same numbers, no duplicate rows
        refresh();
        assertThat(jdbc.sql("select count(*) from report_school_grade_summary where school_id = ? and "
                + "academic_year_id = ?").params(schoolA, yearId).query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("select status from report_refresh_runs order by id desc limit 1").query(String.class)
                .single()).isEqualTo("SUCCEEDED");

        // MN-08: a class S value that cannot be decrypted (e.g. after a bad key rotation) is counted and fails the run
        jdbc.sql("update students set sensitive_enc = ? where id = ?").param(new byte[] {1, 2, 3, 4}).param(poorGirl)
                .update();
        refresh();
        assertThat(jdbc.sql("select status from report_refresh_runs order by id desc limit 1").query(String.class)
                .single()).isEqualTo("FAILED");
        assertThat(jdbc.sql("select sensitive_unreadable from report_refresh_runs order by id desc limit 1")
                .query(Integer.class).single()).isEqualTo(1);
        // N-06: the school keeps its previous ID Poor count instead of losing the girl it can no longer read
        assertThat(jdbc.sql("select sum(id_poor_total) from report_school_grade_summary where school_id = ? and "
                + "academic_year_id = ?").params(schoolA, yearId).query(Integer.class).single()).isEqualTo(1);

        // code review M-2: a school closed since the last run loses its rows, so nothing counts its old students
        jdbc.sql("update schools set is_active = false where id = ?").param(schoolA).update();
        refresh();
        assertThat(jdbc.sql("select count(*) from report_school_grade_summary where school_id = ? and "
                + "academic_year_id = ?").params(schoolA, yearId).query(Long.class).single()).isZero();
        assertThat(jdbc.sql("select count(*) from report_school_grade_summary where school_id = ? and "
                + "academic_year_id = ?").params(schoolB, yearId).query(Long.class).single()).isEqualTo(1);
    }

    /** Runs an export job and downloads its file as the caller. */
    private byte[] exported(Cookie who, String reportCode, String body) throws Exception {
        String job = JsonPath.read(send(post("/api/v1/reports/" + reportCode + "/export"), who, body)
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString(), "$.jobId");
        worker.runPending();
        String view = mvc.perform(get("/api/v1/jobs/" + job).cookie(who)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andReturn().getResponse().getContentAsString();
        String link = JsonPath.read(mvc.perform(get("/api/v1/files/" + JsonPath.read(view, "$.resultFileId"))
                .cookie(who)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                "$.downloadUrl");
        return mvc.perform(get(link).cookie(who)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsByteArray();
    }

    // req: API-RPT-06, FR-RPT-002, S7-T08 (plain layout until EXT-010)
    @Test
    void aDistrictOfficerExportsTheEnrollmentReportToExcelAndPdf() throws Exception {
        long class7A = createClass(schoolA, 7, "7A");
        student("F", class7A, "ACTIVE", false);
        student("M", class7A, "ACTIVE", true);
        student("F", class7A, "DROPPED_OUT", false);
        createClass(schoolB, 8, "8B");
        refresh();
        String area = "\"scope\":\"DISTRICT\",\"id\":" + district + ",\"academicYearId\":" + yearId;

        byte[] xlsx = exported(officer, "enrollment", "{\"format\":\"XLSX\"," + area + "}");
        try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(xlsx))) {
            var sheet = book.getSheetAt(0);
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).contains("Enrollment report");
            assertThat(sheet.getRow(5).getCell(3).getStringCellValue()).isEqualTo("សិស្សសរុប / Students");
            // A grade 7, A total, B grade 8, B total, grand total
            assertThat(sheet.getRow(6).getCell(2).getNumericCellValue()).isEqualTo(7);
            assertThat(sheet.getRow(6).getCell(3).getNumericCellValue()).isEqualTo(2);    // students
            assertThat(sheet.getRow(6).getCell(4).getNumericCellValue()).isEqualTo(1);    // female
            assertThat(sheet.getRow(6).getCell(5).getNumericCellValue()).isEqualTo(1);    // repeaters
            assertThat(sheet.getRow(6).getCell(7).getNumericCellValue()).isEqualTo(1);    // dropouts
            assertThat(sheet.getRow(7).getCell(2).getStringCellValue()).isEqualTo("សរុប / Total");
            int last = sheet.getLastRowNum();
            assertThat(last).isEqualTo(10);
            assertThat(sheet.getRow(last).getCell(0).getStringCellValue()).isEqualTo("សរុបរួម / Grand total");
            assertThat(sheet.getRow(last).getCell(3).getNumericCellValue()).isEqualTo(2);
            assertThat(sheet.getRow(last).getCell(15).getNumericCellValue()).isEqualTo(2);   // classes
        }

        // PDF: Khmer title, Khmer digits, both schools and the grand total
        byte[] pdf = exported(officer, "enrollment", "{\"format\":\"PDF\"," + area + "}");
        assertThat(new String(pdf, java.nio.charset.StandardCharsets.US_ASCII)).startsWith("%PDF");
        String html = kh.sms.support.FakePdfRenderer.LAST_HTML.get();
        assertThat(html).contains("របាយការណ៍ចំនួនសិស្ស").contains("សរុបរួម").contains("<td class=\"n\">២</td>")
                .doesNotContain("<script");
        String nameA = jdbc.sql("select name_kh from schools where id = ?").param(schoolA).query(String.class).single();
        assertThat(html).contains(nameA);

        // the dropout report lists only the school with a dropout
        byte[] drop = exported(officer, "dropouts", "{" + area + "}");
        try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(drop))) {
            var sheet = book.getSheetAt(0);
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).contains("Dropout report");
            assertThat(sheet.getLastRowNum()).isEqualTo(8);   // A grade 7, A total, grand total
            assertThat(sheet.getRow(8).getCell(7).getNumericCellValue()).isEqualTo(1);
        }
        // a director exports their own school
        exported(directorA, "enrollment", "{\"scope\":\"SCHOOL\",\"id\":" + schoolA + ",\"academicYearId\":" + yearId
                + "}");
    }

    // req: API-RPT-06 (same rights as the report)
    @Test
    void anExportIsCheckedLikeTheReport() throws Exception {
        String other = "{\"scope\":\"DISTRICT\",\"id\":" + otherDistrict + "}";
        send(post("/api/v1/reports/enrollment/export"), officer, other).andExpect(status().isNotFound());
        send(post("/api/v1/reports/enrollment/export"), directorA, "{\"scope\":\"DISTRICT\",\"id\":" + district + "}")
                .andExpect(status().isForbidden());
        send(post("/api/v1/reports/enrollment/export"), directorA, "{\"scope\":\"SCHOOL\",\"id\":" + schoolB + "}")
                .andExpect(status().isNotFound());
        send(post("/api/v1/reports/enrollment/export"), officer, "{\"scope\":\"NATIONAL\"}")
                .andExpect(status().isForbidden());
        send(post("/api/v1/reports/marks/export"), officer, "{\"scope\":\"DISTRICT\",\"id\":" + district + "}")
                .andExpect(status().isNotFound());
        send(post("/api/v1/reports/enrollment/export"), officer, "{\"format\":\"CSV\",\"scope\":\"DISTRICT\",\"id\":"
                + district + "}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("format"));
        send(post("/api/v1/reports/enrollment/export"), officer, "{\"scope\":\"DISTRICT\",\"id\":" + district
                + ",\"academicYearId\":987654}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("academicYearId"));
        // the job and its file are the requester's own
        String job = JsonPath.read(send(post("/api/v1/reports/enrollment/export"), officer, "{\"scope\":\"DISTRICT\","
                + "\"id\":" + district + ",\"academicYearId\":" + yearId + "}").andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString(), "$.jobId");
        mvc.perform(get("/api/v1/jobs/" + job).cookie(directorA)).andExpect(status().isNotFound());
    }

    @Test
    void anOfficerSeesOnlyTheirArea() throws Exception {
        String year = String.valueOf(yearId);
        mvc.perform(get("/api/v1/districts/" + otherDistrict + "/dashboard").param("academicYearId", year)
                .cookie(officer)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/districts/" + district + "/dashboard").param("academicYearId", year)
                .cookie(directorA)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/provinces/12/dashboard").param("academicYearId", year).cookie(officer))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/national/dashboard").cookie(officer)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/reports/enrollment").param("scope", "DISTRICT")
                .param("id", String.valueOf(otherDistrict)).cookie(officer)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/reports/enrollment").param("scope", "SCHOOL").param("id", String.valueOf(schoolB))
                .cookie(directorA)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/reports/enrollment").param("scope", "PLANET").cookie(officer))
                .andExpect(status().isUnprocessableContent());
        // the officer reads a school of the district; the school dashboard of another district: 404
        mvc.perform(get("/api/v1/schools/" + schoolA + "/dashboard").cookie(officer)).andExpect(status().isOk());
        send(post("/api/v1/reports/refresh"), officer, "{}").andExpect(status().isForbidden());
    }

    @Test
    void theSchoolDashboardHasNightlyFiguresAndTodayLive() throws Exception {
        jdbc.sql("update academic_years set is_current = false where is_current").update();
        jdbc.sql("update academic_years set is_current = true where id = ?").param(yearId).update();
        long class7A = createClass(schoolA, 7, "7A");
        student("F", class7A, "ACTIVE", false);
        student("M", class7A, "ACTIVE", false);
        // before any refresh: no nightly figures yet, today still answers
        mvc.perform(get("/api/v1/schools/" + schoolA + "/dashboard").cookie(directorA)).andExpect(status().isOk())
                .andExpect(jsonPath("$.dataAsOf").doesNotExist())
                .andExpect(jsonPath("$.today.date").value(notNullValue()))
                .andExpect(jsonPath("$.todayAsOf", notNullValue()));
        store.clear();
        refresh();
        mvc.perform(get("/api/v1/schools/" + schoolA + "/dashboard").cookie(directorA)).andExpect(status().isOk())
                .andExpect(jsonPath("$.academicYearId").value(String.valueOf(yearId)))
                .andExpect(jsonPath("$.dataAsOf", notNullValue()))
                .andExpect(jsonPath("$.totals.studentsTotal").value(2))
                .andExpect(jsonPath("$.grades[0].gradeId").value(7))
                .andExpect(jsonPath("$.today.classesTaken").value(0));
        mvc.perform(get("/api/v1/schools/" + schoolB + "/dashboard").cookie(directorA))
                .andExpect(status().isNotFound());
    }

    @Test
    void theNightlyRefreshIsQueuedOnceANight() {
        try {
            scheduler.queueIfDue();
            assertThat(scheduler.queueIfDue()).as("already queued tonight").isFalse();
            assertThat(jdbc.sql("select count(*) from jobs where job_type = 'REPORT_REFRESH' and status = 'QUEUED'")
                    .query(Long.class).single()).isEqualTo(1);
            // SEC-06: the audit chain check is queued with it
            assertThat(jdbc.sql("select count(*) from jobs where job_type = 'AUDIT_CHAIN_CHECK' and status = 'QUEUED'")
                    .query(Long.class).single()).isEqualTo(1);
        } finally {
            jdbc.sql("delete from jobs where job_type in ('REPORT_REFRESH', 'AUDIT_CHAIN_CHECK') and status = 'QUEUED'")
                    .update();
        }
    }

    @Test
    void theRefreshBecomesDueAt1AmCambodiaTime() {
        // 01:00 in Phnom Penh is 18:00 UTC the day before
        Instant before = Instant.parse("2031-03-01T17:59:00Z");
        Instant after = Instant.parse("2031-03-01T18:01:00Z");
        assertThat(scheduler.lastDue(before)).isEqualTo(Instant.parse("2031-02-28T18:00:00Z"));
        assertThat(scheduler.lastDue(after)).isEqualTo(Instant.parse("2031-03-01T18:00:00Z"));
        assertThat(Duration.between(scheduler.lastDue(before), scheduler.lastDue(after))).isEqualTo(Duration.ofDays(1));
    }
}
