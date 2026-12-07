package kh.sms.people;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.notNullValue;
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
import kh.sms.support.TestAccounts;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 엑셀 가져오기 통합 테스트: 300명 성공, 한 행 오류 → 아무것도 안 들어감 + 보고서.
 * Excel import: a 300-student file imports; one bad row imports nothing and returns a report (S2-T09).
 */
// req: FR-STU-003, API-STU-12, API-STU-13, API-STF-07
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ImportIntegrationTest {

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

    private TestAccounts data;
    private long school;
    private Cookie director;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        data = new TestAccounts(jdbc, passwords);
        school = data.school(data.district());
        String d = TestAccounts.unique("director");
        data.user(d, false, "SCHOOL_DIRECTOR", "SCHOOL", school);
        director = TestAccounts.cookies(mvc, d)[0];
        String name = TestAccounts.unique("I").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, date '2033-11-01', date '2034-08-31')")
                .param(name).update();
        long year = jdbc.sql("select id from academic_years where name = ?").param(name).query(Long.class).single();
        jdbc.sql("update academic_years set is_current = false where is_current").update();
        jdbc.sql("update academic_years set is_current = true where id = ?").param(year).update();
        jdbc.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 7, '7A')")
                .param(school).param(year).update();
    }

    private byte[] template(String url) throws Exception {
        return mvc.perform(get(url).cookie(director))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                .andReturn().getResponse().getContentAsByteArray();
    }

    /** Fills the downloaded template with rows (one String[] per row, in column order). */
    private static byte[] fill(byte[] template, List<String[]> rows) throws Exception {
        try (Workbook book = new XSSFWorkbook(new ByteArrayInputStream(template));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = book.getSheetAt(0);
            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r + 1);
                String[] values = rows.get(r);
                for (int c = 0; c < values.length; c++) {
                    if (values[c] != null) {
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
                        "application/octet-stream", content)).with(csrf()).cookie(director))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private String runImport(String url, String json) throws Exception {
        String body = mvc.perform(post(url).with(csrf()).cookie(director).contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        worker.runPending();
        return JsonPath.read(body, "$.jobId");
    }

    private long count(String sql) {
        return jdbc.sql(sql).param(school).query(Long.class).single();
    }

    @Test
    void threeHundredStudentsImportWithGuardiansAndClass() throws Exception {
        byte[] template = template("/api/v1/students/import-template");
        List<String[]> rows = new java.util.ArrayList<>();
        for (int i = 0; i < 300; i++) {
            // pairs of siblings share a guardian; every third student goes into 7A
            String family = "ម្តាយ " + (i / 2);
            rows.add(new String[] {null, "សិស្ស " + i, "Student " + i, i % 2 == 0 ? "ប្រុស" : "F",
                "2014-0" + (1 + i % 9) + "-1" + (i % 10), "ភ្នំពេញ", "ភូមិ១", null, i % 3 == 0 ? "7a" : null,
                family, "ម្តាយ", "012 " + String.format("%06d", i / 2)});
        }
        String file = upload(fill(template, rows));
        String job = runImport("/api/v1/schools/" + school + "/students/import", "{\"fileId\":" + file + "}");
        mvc.perform(get("/api/v1/jobs/" + job).cookie(director))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.result.students").value(300))
                .andExpect(jsonPath("$.result.guardians").value(150))
                .andExpect(jsonPath("$.result.enrollments").value(100));
        assertThat(count("select count(*) from students where school_id = ? and student_code like 'TMP-%'"))
                .isEqualTo(300);
        assertThat(count("select count(*) from enrollments where school_id = ? and status = 'ACTIVE'")).isEqualTo(100);
        assertThat(count("select count(*) from audit_logs where school_id = ? and table_name = 'students'"
                + " and reason like 'IMPORT job%'")).isEqualTo(300);
        mvc.perform(get("/api/v1/schools/" + school + "/classes").cookie(director))
                .andExpect(jsonPath("$.items[0].students").value(100));

        // the same file again: every row now looks like an existing student → nothing imported
        String again = upload(fill(template, rows));
        String job2 = runImport("/api/v1/schools/" + school + "/students/import", "{\"fileId\":" + again + "}");
        mvc.perform(get("/api/v1/jobs/" + job2).cookie(director).header("Accept-Language", "en"))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.error.code").value("IMPORT_ROW_ERRORS"));
        assertThat(count("select count(*) from students where school_id = ?")).isEqualTo(300);
    }

    @Test
    void oneBadRowImportsNothingAndReportsInTheUsersLanguage() throws Exception {
        byte[] template = template("/api/v1/students/import-template");
        List<String[]> rows = List.of(
                new String[] {null, "សុខា", null, "M", "2015-02-01", null, null, null, "7A", null, null, null},
                new String[] {null, "ដារា", null, "X", "២០១៥-០២-៣០", null, null, null, "9Z", null, "UNCLE", "abc"},
                new String[] {"TMP-12345", null, null, "F", "2015-02-01", null, null, null, null, null, null, null});
        String file = upload(fill(template, rows));
        String job = runImport("/api/v1/schools/" + school + "/students/import", "{\"fileId\":" + file + "}");
        String body = mvc.perform(get("/api/v1/jobs/" + job).cookie(director).header("Accept-Language", "en"))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.error.code").value("IMPORT_ROW_ERRORS"))
                .andExpect(jsonPath("$.error.message").value(
                        "2 rows have errors. Nothing was imported. Download the error report to fix them."))
                .andExpect(jsonPath("$.resultFileId", notNullValue()))
                .andReturn().getResponse().getContentAsString();
        assertThat(count("select count(*) from students where school_id = ?")).isZero();

        // the report (owner only) lists every problem next to the row, in Khmer (the user's language)
        String reportId = JsonPath.read(body, "$.resultFileId");
        String link = ((String) JsonPath.read(mvc.perform(get("/api/v1/files/" + reportId).cookie(director))
                .andReturn().getResponse().getContentAsString(), "$.downloadUrl"));
        byte[] report = mvc.perform(get(link).cookie(director)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (Workbook book = new XSSFWorkbook(new ByteArrayInputStream(report))) {
            Sheet sheet = book.getSheetAt(0);
            int errorColumn = 12;
            assertThat(sheet.getRow(0).getCell(errorColumn).getStringCellValue()).isEqualTo("កំហុស");
            assertThat(sheet.getRow(1).getCell(errorColumn)).isNull();
            String second = sheet.getRow(2).getCell(errorColumn).getStringCellValue();
            assertThat(second.split("\n")).hasSize(6);
            assertThat(second).contains("ភេទ").contains("ថ្ងៃខែឆ្នាំកំណើត").contains("ថ្នាក់").contains("ត្រូវជា");
            String third = sheet.getRow(3).getCell(errorColumn).getStringCellValue();
            assertThat(third).contains("អត្តលេខសិស្ស").contains("ឈ្មោះ (ខ្មែរ)");
        }
    }

    @Test
    void templateMismatchAndAccessRules() throws Exception {
        byte[] other = template("/api/v1/staff/import-template");
        String file = upload(fill(other, List.<String[]>of(new String[] {"X1", "x", null, null, null, null,
            "TEACHER", "2025-01-01"})));
        String job = runImport("/api/v1/schools/" + school + "/students/import", "{\"fileId\":" + file + "}");
        mvc.perform(get("/api/v1/jobs/" + job).cookie(director))
                .andExpect(jsonPath("$.error.code").value("IMPORT_TEMPLATE_INVALID"));

        // another school's director cannot import into this school or use this director's file
        long otherSchool = data.school(data.district());
        String d = TestAccounts.unique("dirB");
        data.user(d, false, "SCHOOL_DIRECTOR", "SCHOOL", otherSchool);
        Cookie directorB = TestAccounts.cookies(mvc, d)[0];
        mvc.perform(post("/api/v1/schools/" + school + "/students/import").with(csrf()).cookie(directorB)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"fileId\":" + file + "}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/schools/" + otherSchool + "/students/import").with(csrf()).cookie(directorB)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"fileId\":" + file + "}"))
                .andExpect(jsonPath("$.errors[0].field").value("fileId"));
        String t = TestAccounts.unique("teacher");
        data.user(t, false, "TEACHER", "SCHOOL", school);
        mvc.perform(get("/api/v1/students/import-template").cookie(TestAccounts.cookies(mvc, t)[0]))
                .andExpect(status().isForbidden());
    }

    @Test
    void staffImportAddsRecordsWithAssignments() throws Exception {
        byte[] template = template("/api/v1/staff/import-template");
        String code = TestAccounts.unique("S").replace(".", "");
        String file = upload(fill(template, List.of(
                new String[] {code, "គ្រូ ១", "Teacher One", "ស្រី", "1990-01-01", "012 111 222", "គ្រូ", "1/11/2025"},
                new String[] {null, "នាយក", null, "M", null, null, "DIRECTOR", "2025-11-01"})));
        String job = runImport("/api/v1/schools/" + school + "/staff/import", "{\"fileId\":" + file + "}");
        mvc.perform(get("/api/v1/jobs/" + job).cookie(director))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.result.staff").value(2));
        mvc.perform(get("/api/v1/schools/" + school + "/staff").cookie(director))
                .andExpect(jsonPath("$.items.length()").value(2));

        // the same code again and a bad position → nothing imported
        String bad = upload(fill(template, List.of(
                new String[] {code, "x", null, null, null, null, "TEACHER", "2025-11-01"},
                new String[] {null, "y", null, null, null, null, "COOK", "soon"})));
        String job2 = runImport("/api/v1/schools/" + school + "/staff/import", "{\"fileId\":" + bad + "}");
        mvc.perform(get("/api/v1/jobs/" + job2).cookie(director))
                .andExpect(jsonPath("$.error.code").value("IMPORT_ROW_ERRORS"));
        assertThat(count("select count(*) from school_staff where school_id = ?")).isEqualTo(2);
    }
}
