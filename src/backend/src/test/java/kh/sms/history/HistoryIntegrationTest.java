package kh.sms.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 학생 이력: 연표 순서와 출처, 이전 학년·증명서 입력, 가져오기 행별 오류, 다른 학교는 전학으로만.
 * Student history: timeline order and sources, prior years and certificates by hand, the prior-year import with
 * row-by-row errors (safe to run twice), and another school reaching the history only through a transfer.
 */
// req: S7-T05, API-STU-11, API-TRF-05/07/08, FR-STU-006/007, FR-TRF-005, BR-008
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class HistoryIntegrationTest {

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
    private long schoolA;
    private long schoolB;
    private long yearId;
    private long class7B;
    private Cookie directorA;
    private Cookie directorB;
    private Cookie directorC;
    private Cookie teacherA;
    private long student;
    private String studentCode;
    private Cookie parent;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        data = new TestAccounts(jdbc, passwords);
        long district = data.district();
        schoolA = data.school(district);
        schoolB = data.school(district);
        long schoolC = data.school(district);
        LocalDate today = LocalDate.now();
        String year = TestAccounts.unique("H").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .params(year, today.minusDays(100), today.plusDays(200)).update();
        yearId = jdbc.sql("select id from academic_years where name = ?").param(year).query(Long.class).single();
        long class7A = createClass(schoolA, 7, "7A");
        class7B = createClass(schoolB, 7, "7B");
        directorA = login("SCHOOL_DIRECTOR", schoolA);
        directorB = login("SCHOOL_DIRECTOR", schoolB);
        directorC = login("SCHOOL_DIRECTOR", schoolC);
        teacherA = login("TEACHER", schoolA);
        studentCode = TestAccounts.unique("HIS").toUpperCase();
        jdbc.sql("insert into students (student_code, school_id, name_kh, name_latin, gender, date_of_birth) "
                + "values (?, ?, 'ប្រវត្តិ', 'History', 'M', date '2013-05-06')").params(studentCode, schoolA).update();
        student = jdbc.sql("select id from students where student_code = ?").param(studentCode).query(Long.class)
                .single();
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) values (?, ?, ?, ?)")
                .params(student, class7A, schoolA, today.minusDays(90)).update();
        String p = TestAccounts.unique("his.parent");
        long parentUser = data.user(p, false, "PARENT", "SELF", null);
        jdbc.sql("insert into guardians (name_kh, registered_school_id, user_id, phone) values ('ឪពុក', ?, ?, "
                + "'012777666')").params(schoolA, parentUser).update();
        jdbc.sql("insert into student_guardians (student_id, guardian_id, relationship, is_primary) "
                + "select ?, id, 'FATHER', true from guardians where user_id = ?").params(student, parentUser).update();
        parent = TestAccounts.cookies(mvc, p)[0];
    }

    private Cookie login(String role, long school) throws Exception {
        String n = TestAccounts.unique("his." + role.toLowerCase());
        data.user(n, false, role, "SCHOOL", school);
        return TestAccounts.cookies(mvc, n)[0];
    }

    private long createClass(long school, int grade, String name) {
        jdbc.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, ?, ?)")
                .params(school, yearId, grade, name).update();
        return jdbc.sql("select id from classes where school_id = ? and name = ?").params(school, name)
                .query(Long.class).single();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Cookie who, String body) throws Exception {
        return mvc.perform(request.with(csrf()).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String prior(String year, int grade, String result) {
        return "{\"academicYear\":\"" + year + "\",\"gradeId\":" + grade + ",\"schoolName\":\"Village school\","
                + "\"result\":\"" + result + "\",\"average\":7.25}";
    }

    @Test
    void theTimelineRunsFromGrade1InOrderWithItsSourcesAndFollowsATransfer() throws Exception {
        String base = "/api/v1/students/" + student;
        String added = send(post(base + "/prior-education"), directorA, prior("2020-2021", 2, "PROMOTED"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.average").value("7.25"))
                .andReturn().getResponse().getContentAsString();
        send(post(base + "/prior-education"), directorA, prior("2019-2020", 1, "PROMOTED"))
                .andExpect(status().isCreated());
        // one record per year and grade; the year must be YYYY-(YYYY+1) and not in the future
        send(post(base + "/prior-education"), directorA, prior("2020-2021", 2, "REPEAT"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRIOR_YEAR_EXISTS"));
        send(post(base + "/prior-education"), directorA, prior("2020-2022", 13, "MAYBE"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[*].field").value(contains("academicYear", "gradeId", "result")));
        send(post(base + "/prior-education"), directorA, prior("2099-2100", 3, "PROMOTED"))
                .andExpect(status().isUnprocessableContent());
        send(post(base + "/prior-education"), teacherA, prior("2021-2022", 3, "PROMOTED"))
                .andExpect(status().isForbidden());
        // edits check the version
        String id = JsonPath.read(added, "$.priorEducationId");
        send(put(base + "/prior-education/" + id), directorA, prior("2020-2021", 2, "REPEAT")
                .replace("}", ",\"version\":3}")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        send(put(base + "/prior-education/" + id), directorA, prior("2020-2021", 2, "REPEAT")
                .replace("}", ",\"version\":0}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("REPEAT")).andExpect(jsonPath("$.version").value(1));

        // a certificate and a national exam
        send(post(base + "/certificates"), directorA, "{\"certificateType\":\"PRIMARY_COMPLETION\","
                + "\"academicYear\":\"2024-2025\",\"certificateNumber\":\"PC-123\",\"issuedOn\":\"2025-08-01\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.academicYear").value("2024-2025"));
        send(post(base + "/certificates"), directorA, "{\"certificateType\":\"GOLD\"}")
                .andExpect(status().isUnprocessableContent());
        jdbc.sql("insert into national_exam_results (student_id, academic_year_id, school_id, exam_type, passed, "
                + "overall_grade, entered_by) values (?, ?, ?, 'GRADE_9', true, 'B', (select min(id) from users))")
                .params(student, yearId, schoolA).update();

        // another school sees nothing before a transfer
        mvc.perform(get(base + "/history").cookie(directorB)).andExpect(status().isNotFound());
        mvc.perform(get(base + "/prior-education").cookie(directorB)).andExpect(status().isNotFound());

        String transfer = JsonPath.read(send(post("/api/v1/transfers"), directorA, "{\"studentId\":" + student
                + ",\"toSchoolId\":" + schoolB + ",\"transferType\":\"MID_YEAR\",\"reason\":\"Moved\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        send(post("/api/v1/transfers/" + transfer + "/accept"), directorB, "{\"version\":0,\"classId\":" + class7B
                + "}").andExpect(status().isOk());

        // after the transfer: B sees the whole timeline, A and C nothing
        mvc.perform(get(base + "/history").cookie(directorB)).andExpect(status().isOk())
                .andExpect(jsonPath("$.years[*].source").value(contains("PRIOR", "PRIOR", "ENROLLMENT", "ENROLLMENT")))
                .andExpect(jsonPath("$.years[0].academicYear").value("2019-2020"))
                .andExpect(jsonPath("$.years[1].result").value("REPEAT"))
                .andExpect(jsonPath("$.years[1].schoolName").value("Village school"))
                .andExpect(jsonPath("$.years[2].status").value("TRANSFERRED_OUT"))
                .andExpect(jsonPath("$.years[2].schoolId").value(String.valueOf(schoolA)))
                .andExpect(jsonPath("$.years[3].status").value("ACTIVE"))
                .andExpect(jsonPath("$.years[3].schoolId").value(String.valueOf(schoolB)))
                .andExpect(jsonPath("$.transfers", hasSize(1)))
                .andExpect(jsonPath("$.transfers[0].status").value("ACCEPTED"))
                .andExpect(jsonPath("$.nationalExams[0].overallGrade").value("B"))
                .andExpect(jsonPath("$.certificates[0].certificateNumber").value("PC-123"));
        mvc.perform(get(base + "/history").cookie(directorA)).andExpect(status().isNotFound());
        mvc.perform(get(base + "/history").cookie(directorC)).andExpect(status().isNotFound());
        // B now edits; the certificate list names the earlier issuing school
        mvc.perform(get(base + "/prior-education").cookie(directorB)).andExpect(jsonPath("$", hasSize(2)));

        // the family sees the same years, without transfers; another family nothing
        mvc.perform(get("/api/v1/me/children/" + student + "/history").cookie(parent)).andExpect(status().isOk())
                .andExpect(jsonPath("$.years", hasSize(4))).andExpect(jsonPath("$.transfers", hasSize(0)));
        mvc.perform(get("/api/v1/me/children/" + student + "/history").cookie(directorB))
                .andExpect(status().isNotFound());
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'prior_education_records' "
                + "and school_id = ?").param(schoolA).query(Long.class).single()).isEqualTo(3);
    }

    @Test
    void theImportReportsEveryRowProblemImportsNothingThenRunsTwiceSafely() throws Exception {
        byte[] template = mvc.perform(get("/api/v1/prior-education/import-template").cookie(directorA))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        mvc.perform(get("/api/v1/prior-education/import-template").cookie(teacherA)).andExpect(status().isForbidden());
        String otherCode = TestAccounts.unique("OTH").toUpperCase();
        jdbc.sql("insert into students (student_code, school_id, name_kh, name_latin, gender, date_of_birth) values (?, ?, 'ផ្សេង', 'Other', 'F', date '2013-01-01')")
                .params(otherCode, schoolB).update();

        List<String[]> bad = List.of(
                new String[] {studentCode, "២០១៩-២០២០", "១", "Village school", "ឡើងថ្នាក់", "8.5", null},
                new String[] {otherCode, "2019-2021", "13", null, "MAYBE", "-1", null},
                new String[] {studentCode, "2019-2020", "1", "Village school", "PROMOTED", null, null});
        String job = runImport(upload(fill(template, bad)));
        String body = mvc.perform(get("/api/v1/jobs/" + job).cookie(directorA).header("Accept-Language", "en"))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.error.code").value("IMPORT_ROW_ERRORS"))
                .andReturn().getResponse().getContentAsString();
        assertThat(priorCount()).isZero();
        byte[] report = download(JsonPath.read(body, "$.resultFileId"));
        try (Workbook book = new XSSFWorkbook(new ByteArrayInputStream(report))) {
            Sheet sheet = book.getSheetAt(0);
            int errors = 7;
            assertThat(sheet.getRow(1).getCell(errors)).isNull();
            // another school's student is not found here (reached only through a transfer); every problem listed
            String second = sheet.getRow(2).getCell(errors).getStringCellValue();
            assertThat(second.split("\n")).hasSize(6);
            assertThat(second).contains(otherCode);
            assertThat(sheet.getRow(3).getCell(errors).getStringCellValue()).isNotBlank();   // same year twice
        }

        List<String[]> good = List.of(
                new String[] {studentCode, "២០១៩-២០២០", "១", "Village school", "ឡើងថ្នាក់", "8.5", null},
                new String[] {studentCode, "2020-2021", "2", "Village school", "REPEAT", null, "moved"});
        String first = runImport(upload(fill(template, good)));
        mvc.perform(get("/api/v1/jobs/" + first).cookie(directorA))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.result.added").value(2)).andExpect(jsonPath("$.result.replaced").value(0));
        String again = runImport(upload(fill(template, good)));
        mvc.perform(get("/api/v1/jobs/" + again).cookie(directorA))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.result.added").value(0)).andExpect(jsonPath("$.result.replaced").value(2));
        assertThat(priorCount()).isEqualTo(2);
        mvc.perform(get("/api/v1/students/" + student + "/prior-education").cookie(directorA))
                .andExpect(jsonPath("$[0].academicYear").value("2019-2020"))
                .andExpect(jsonPath("$[0].result").value("PROMOTED"))
                .andExpect(jsonPath("$[0].average").value("8.5"));
        // only for the caller's own school
        send(post("/api/v1/schools/" + schoolB + "/prior-education/import"), directorA, "{\"fileId\":1}")
                .andExpect(status().isNotFound());
    }

    private long priorCount() {
        return jdbc.sql("select count(*) from prior_education_records where student_id = ?").param(student)
                .query(Long.class).single();
    }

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
                        "application/octet-stream", content)).with(csrf()).cookie(directorA))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private String runImport(String fileId) throws Exception {
        String body = send(post("/api/v1/schools/" + schoolA + "/prior-education/import"), directorA,
                "{\"fileId\":" + fileId + "}").andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        worker.runPending();
        return JsonPath.read(body, "$.jobId");
    }

    private byte[] download(String fileId) throws Exception {
        String link = JsonPath.read(mvc.perform(get("/api/v1/files/" + fileId).cookie(directorA))
                .andReturn().getResponse().getContentAsString(), "$.downloadUrl");
        return mvc.perform(get(link).cookie(directorA)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
    }
}
