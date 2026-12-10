package kh.sms.exam;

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
 * 국가시험 결과: 학생 코드로만 연결(추측 없음), 가족은 자기 자녀만, 학교 명단은 학생이 떠나도 유지, 가져오기 행별 오류.
 * National exam results: matched by student code only (never guessed), the family sees only its own child, the
 * school's pass list keeps a student who moved on, and the import reports unmatched rows.
 */
// req: S7-T06, API-NEX-01..03, FR-RES-006, BR-041
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NationalExamIntegrationTest {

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
    private long class9B;
    private Cookie directorA;
    private Cookie directorB;
    private Cookie teacherA;
    private long sokha;
    private String sokhaCode;
    private long dara;
    private String daraCode;
    private Cookie parent;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        data = new TestAccounts(jdbc, passwords);
        long district = data.district();
        schoolA = data.school(district);
        schoolB = data.school(district);
        LocalDate today = LocalDate.now();
        String year = TestAccounts.unique("N").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .params(year, today.minusDays(100), today.plusDays(200)).update();
        yearId = jdbc.sql("select id from academic_years where name = ?").param(year).query(Long.class).single();
        long class9A = createClass(schoolA, "9A");
        class9B = createClass(schoolB, "9B");
        directorA = login("SCHOOL_DIRECTOR", schoolA);
        directorB = login("SCHOOL_DIRECTOR", schoolB);
        teacherA = login("TEACHER", schoolA);
        sokhaCode = TestAccounts.unique("NXA").toUpperCase();
        sokha = student(sokhaCode, "សុខា", "F", class9A);
        daraCode = TestAccounts.unique("NXB").toUpperCase();
        dara = student(daraCode, "ដារា", "M", class9A);
        String p = TestAccounts.unique("nex.parent");
        long parentUser = data.user(p, false, "PARENT", "SELF", null);
        jdbc.sql("insert into guardians (name_kh, registered_school_id, user_id, phone) values ('ម្តាយ', ?, ?, "
                + "'012555444')").params(schoolA, parentUser).update();
        jdbc.sql("insert into student_guardians (student_id, guardian_id, relationship, is_primary) "
                + "select ?, id, 'MOTHER', true from guardians where user_id = ?").params(sokha, parentUser).update();
        parent = TestAccounts.cookies(mvc, p)[0];
    }

    private long student(String code, String name, String gender, long classId) {
        jdbc.sql("insert into students (student_code, school_id, name_kh, name_latin, gender, date_of_birth) "
                + "values (?, ?, ?, 'Student', ?, date '2010-02-03')").params(code, schoolA, name, gender).update();
        long id = jdbc.sql("select id from students where student_code = ?").param(code).query(Long.class).single();
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on) values (?, ?, ?, ?)")
                .params(id, classId, schoolA, LocalDate.now().minusDays(90)).update();
        return id;
    }

    private Cookie login(String role, long school) throws Exception {
        String n = TestAccounts.unique("nex." + role.toLowerCase());
        data.user(n, false, role, "SCHOOL", school);
        return TestAccounts.cookies(mvc, n)[0];
    }

    private long createClass(long school, String name) {
        jdbc.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 9, ?)")
                .params(school, yearId, name).update();
        return jdbc.sql("select id from classes where school_id = ? and name = ?").params(school, name)
                .query(Long.class).single();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Cookie who, String body) throws Exception {
        return mvc.perform(request.with(csrf()).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String result(String code, String grade) {
        return "{\"studentCode\":\"" + code + "\",\"academicYearId\":" + yearId + ",\"examType\":\"GRADE_9\","
                + "\"candidateNumber\":\"០០១២\",\"overallGrade\":\"" + grade + "\",\"totalScore\":412.5,"
                + "\"subjectGrades\":{\"math\":\"a\",\"KHMER\":\"B\"}}";
    }

    private String passList(Cookie who) throws Exception {
        return mvc.perform(get("/api/v1/schools/" + schoolA + "/national-exams").param("academicYearId",
                String.valueOf(yearId)).param("examType", "GRADE_9").cookie(who)).andReturn().getResponse()
                .getContentAsString();
    }

    @Test
    void resultsAreMatchedByCodeSeenByTheFamilyAndKeptOnTheSchoolList() throws Exception {
        String base = "/api/v1/schools/" + schoolA + "/national-exams";
        String added = send(post(base), directorA, result(sokhaCode.toLowerCase(), "b"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.studentId").value(String.valueOf(sokha)))
                .andExpect(jsonPath("$.overallGrade").value("B")).andExpect(jsonPath("$.passed").value(true))
                .andExpect(jsonPath("$.candidateNumber").value("0012"))
                .andExpect(jsonPath("$.subjectGrades.MATH").value("A"))
                .andReturn().getResponse().getContentAsString();
        // not guessed: an unknown code or another school's student is refused
        send(post(base), directorA, result("NOPE-1", "B")).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("STUDENT_CODE_NOT_FOUND"));
        send(post(base), directorA, result(sokhaCode, "C")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NATIONAL_EXAM_EXISTS"));
        send(post(base), directorA, result(daraCode, "G").replace("}}", "},\"trackId\":1}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[*].field").value(contains("overallGrade", "trackId")));
        send(post(base), teacherA, result(daraCode, "F")).andExpect(status().isForbidden());
        send(post(base), directorA, result(daraCode, "F")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.passed").value(false));

        // edit with the version
        String id = JsonPath.read(added, "$.examResultId");
        send(put("/api/v1/national-exams/" + id), directorA, result(sokhaCode, "A").replace("}}", "},\"version\":4}"))
                .andExpect(status().isConflict());
        send(put("/api/v1/national-exams/" + id), directorA, result(sokhaCode, "A").replace("}}", "},\"version\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.overallGrade").value("A"))
                .andExpect(jsonPath("$.version").value(1));
        send(put("/api/v1/national-exams/" + id), directorB, result(sokhaCode, "A").replace("}}", "},\"version\":1}"))
                .andExpect(status().isNotFound());

        // the family sees its own child only
        mvc.perform(get("/api/v1/students/" + sokha + "/national-exams").cookie(parent)).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].overallGrade").value("A"));
        mvc.perform(get("/api/v1/students/" + dara + "/national-exams").cookie(parent))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/students/" + sokha + "/national-exams").cookie(directorB))
                .andExpect(status().isNotFound());

        // the pass list: counts, then the student moves to B and stays on A's list (and B sees the result)
        String list = passList(directorA);
        assertThat((Integer) JsonPath.read(list, "$.sat")).isEqualTo(2);
        assertThat((Integer) JsonPath.read(list, "$.passed")).isEqualTo(1);
        assertThat((Integer) JsonPath.read(list, "$.female")).isEqualTo(1);
        mvc.perform(get("/api/v1/schools/" + schoolA + "/national-exams").param("academicYearId",
                String.valueOf(yearId)).param("examType", "GRADE_9").cookie(directorB)).andExpect(status().isNotFound());
        String transfer = JsonPath.read(send(post("/api/v1/transfers"), directorA, "{\"studentId\":" + sokha
                + ",\"toSchoolId\":" + schoolB + ",\"transferType\":\"BETWEEN_YEARS\",\"reason\":\"Moved\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        send(post("/api/v1/transfers/" + transfer + "/accept"), directorB, "{\"version\":0,\"classId\":" + class9B
                + "}").andExpect(status().isOk());
        assertThat((Integer) JsonPath.read(passList(directorA), "$.sat")).isEqualTo(2);
        assertThat((String) JsonPath.read(passList(directorA), "$.results[0].nameKh")).isNotBlank();
        mvc.perform(get("/api/v1/students/" + sokha + "/national-exams").cookie(directorB)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].schoolId").value(String.valueOf(schoolA)));
        mvc.perform(get("/api/v1/students/" + sokha + "/history").cookie(directorB))
                .andExpect(jsonPath("$.nationalExams[0].overallGrade").value("A"));
        // A still edits its result after the student left (system write after the check)
        send(put("/api/v1/national-exams/" + id), directorA, result(sokhaCode, "B").replace("}}", "},\"version\":1}"))
                .andExpect(status().isOk());
    }

    @Test
    void theImportReportsUnmatchedRowsAndRunsTwiceSafely() throws Exception {
        byte[] template = mvc.perform(get("/api/v1/national-exams/import-template").cookie(directorA))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        String otherCode = TestAccounts.unique("NXO").toUpperCase();
        jdbc.sql("insert into students (student_code, school_id, name_kh, name_latin, gender, date_of_birth) "
                + "values (?, ?, 'ផ្សេង', 'Other', 'F', date '2010-01-01')").params(otherCode, schoolB).update();
        String importUrl = "/api/v1/schools/" + schoolA + "/national-exams/import";
        send(post(importUrl), directorA, "{\"fileId\":1,\"academicYearId\":" + yearId + ",\"examType\":\"GRADE_7\"}")
                .andExpect(status().isUnprocessableContent());

        String job = runImport(importUrl, upload(fill(template, List.of(
                new String[] {sokhaCode, "1", "A", "450", null, null},
                new String[] {otherCode, "2", "B", null, null, null},
                new String[] {"UNKNOWN-9", "3", "Z", "abc", "maybe", "Science"}))));
        String body = mvc.perform(get("/api/v1/jobs/" + job).cookie(directorA).header("Accept-Language", "en"))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.error.code").value("IMPORT_ROW_ERRORS"))
                .andReturn().getResponse().getContentAsString();
        assertThat(jdbc.sql("select count(*) from national_exam_results where school_id = ?").param(schoolA)
                .query(Long.class).single()).isZero();
        try (Workbook book = new XSSFWorkbook(new ByteArrayInputStream(download(JsonPath.read(body,
                "$.resultFileId"))))) {
            Sheet sheet = book.getSheetAt(0);
            int errors = 6;
            assertThat(sheet.getRow(1).getCell(errors)).isNull();
            assertThat(sheet.getRow(2).getCell(errors).getStringCellValue()).contains(otherCode);
            assertThat(sheet.getRow(3).getCell(errors).getStringCellValue().split("\n")).hasSize(5);
        }

        List<String[]> good = List.of(
                new String[] {sokhaCode, "១", "a", "450.5", null, null},
                new String[] {daraCode, "2", "F", null, "បាទ", null});
        String first = runImport(importUrl, upload(fill(template, good)));
        mvc.perform(get("/api/v1/jobs/" + first).cookie(directorA)).andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.result.added").value(2));
        String again = runImport(importUrl, upload(fill(template, good)));
        mvc.perform(get("/api/v1/jobs/" + again).cookie(directorA))
                .andExpect(jsonPath("$.result.replaced").value(2));
        String list = passList(directorA);
        assertThat((Integer) JsonPath.read(list, "$.sat")).isEqualTo(2);
        // "passed" from the sheet overrides the grade (as published)
        assertThat((Integer) JsonPath.read(list, "$.passed")).isEqualTo(2);
        assertThat((String) JsonPath.read(list, "$.results[0].candidateNumber")).isEqualTo("1");

        // S7-SEC-02: a result another school recorded (the student sat the exam there) is never replaced or moved
        jdbc.sql("""
                update national_exam_results set school_id = ?, overall_grade = 'C'
                where student_id = (select id from students where student_code = ?)""")
                .params(schoolB, sokhaCode).update();
        String refused = runImport(importUrl, upload(fill(template, good)));
        mvc.perform(get("/api/v1/jobs/" + refused).cookie(directorA))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.error.code").value("IMPORT_ROW_ERRORS"));
        assertThat(jdbc.sql("""
                        select school_id || ':' || overall_grade from national_exam_results
                        where student_id = (select id from students where student_code = ?)""")
                .param(sokhaCode).query(String.class).single()).isEqualTo(schoolB + ":C");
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

    private String runImport(String url, String fileId) throws Exception {
        String body = send(post(url), directorA, "{\"fileId\":" + fileId + ",\"academicYearId\":" + yearId
                + ",\"examType\":\"GRADE_9\"}").andExpect(status().isAccepted())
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
