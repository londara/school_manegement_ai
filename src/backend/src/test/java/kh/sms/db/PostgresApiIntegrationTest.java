package kh.sms.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import kh.sms.jobs.JobWorker;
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
class PostgresApiIntegrationTest extends PostgresApiTestBase {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private InMemoryFastStore store;
    @Autowired
    private JobWorker worker;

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
        assertThat(owner.sql("select count(*) from pg_class where relname in (?, ?)")
                .param("attendance_sessions_y" + id).param("attendance_records_y" + id).query(Long.class).single())
                .isEqualTo(2);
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
}
