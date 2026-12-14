package kh.sms.scores;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Map;
import kh.sms.jobs.JobWorker;
import kh.sms.shared.redis.InMemoryFastStore;
import kh.sms.support.TestAccounts;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.hamcrest.Matchers;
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

/**
 * 성적 엑셀 가져오기 통합 테스트: 양식 왕복, 행 오류 보고서, 잠금, 담당 과목, 본인 업로드.
 * Excel score import: the template lists the class's students with their current scores and round-trips; every
 * row problem (unknown or repeated student, not a number, over the max, too many decimals, score with absent)
 * imports nothing and comes back in a report; locked tests, other teachers and other users' files are refused.
 */
// req: FR-SCO-003, API-SCO-05, BR-031..034, S4-T08
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ScoreImportIntegrationTest {

    private static final LocalDate START = LocalDate.of(2093, 11, 1);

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
    private kh.sms.scores.application.ScoreService scoreService;
    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactions;

    private long school;
    private long period;
    private long maths;
    private long classA;
    private final List<Long> enrollments = new ArrayList<>();
    private final List<String> codes = new ArrayList<>();
    private Cookie director;
    private Cookie homeroom;
    private Cookie otherTeacher;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        enrollments.clear();
        codes.clear();
        TestAccounts data = new TestAccounts(jdbc, passwords);
        school = data.school(data.district());
        String name = TestAccounts.unique("I").substring(0, 10);
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .param(name).param(START).param(START.plusMonths(10).minusDays(1)).update();
        long year = jdbc.sql("select id from academic_years where name = ?").param(name).query(Long.class).single();
        jdbc.sql("insert into semesters (academic_year_id, number, start_date, end_date) values (?, 1, ?, ?)")
                .param(year).param(START).param(START.plusMonths(5).minusDays(1)).update();
        jdbc.sql("""
                        insert into assessment_periods (academic_year_id, semester_id, period_type, period_month, name_kh,
                                                        name_en)
                        select ?, id, 'MONTHLY_TEST', 12, 'ប្រឡងខែធ្នូ', 'December test' from semesters
                        where academic_year_id = ?""").param(year).param(year).update();
        period = jdbc.sql("select id from assessment_periods where academic_year_id = ?").param(year)
                .query(Long.class).single();
        String code = TestAccounts.unique("SUB");
        jdbc.sql("insert into subjects (code, name_kh, name_en) values (?, 'គណិតវិទ្យា', 'Mathematics')").param(code)
                .update();
        maths = jdbc.sql("select id from subjects where code = ?").param(code).query(Long.class).single();
        jdbc.sql("insert into curriculum_subjects (academic_year_id, grade_id, subject_id, max_score, coefficient) "
                + "values (?, 7, ?, 50, 2)").param(year).param(maths).update();
        jdbc.sql("insert into classes (school_id, academic_year_id, grade_id, name) values (?, ?, 7, '7A')")
                .param(school).param(year).update();
        classA = jdbc.sql("select id from classes where school_id = ? and academic_year_id = ?").param(school)
                .param(year).query(Long.class).single();
        for (String student : List.of("ដារា", "សុខា", "វណ្ណា")) {
            enroll(student, null);
        }
        enroll("លាឈប់", LocalDate.of(2093, 12, 10));   // left before the test month ended: not on the sheet
        enrollments.removeLast();
        codes.removeLast();

        String d = TestAccounts.unique("dir");
        data.user(d, false, "SCHOOL_DIRECTOR", "SCHOOL", school);
        director = TestAccounts.cookies(mvc, d)[0];
        String h = TestAccounts.unique("home");
        long homeroomUser = data.user(h, false, "TEACHER", "SCHOOL", school);
        homeroom = TestAccounts.cookies(mvc, h)[0];
        jdbc.sql("update classes set homeroom_staff_id = ? where id = ?").param(staffFor(homeroomUser)).param(classA)
                .update();
        String o = TestAccounts.unique("other");
        long otherUser = data.user(o, false, "TEACHER", "SCHOOL", school);
        otherTeacher = TestAccounts.cookies(mvc, o)[0];
        staffFor(otherUser);
    }

    private void enroll(String nameKh, LocalDate leftOn) {
        String code = TestAccounts.unique("TMP-IM");
        jdbc.sql("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values (?, ?, ?, 'F', "
                + "date '2080-01-01')").param(code).param(school).param(nameKh).update();
        jdbc.sql("insert into enrollments (student_id, class_id, school_id, enrolled_on, left_on, status) "
                        + "select id, ?, ?, ?, ?, ? from students where student_code = ?")
                .param(classA).param(school).param(START).param(leftOn)
                .param(leftOn == null ? "ACTIVE" : "TRANSFERRED_OUT").param(code).update();
        enrollments.add(jdbc.sql("select e.id from enrollments e join students s on s.id = e.student_id "
                + "where s.student_code = ?").param(code).query(Long.class).single());
        codes.add(code);
    }

    private long staffFor(long userId) {
        String code = TestAccounts.unique("ST");
        jdbc.sql("insert into staff (registered_school_id, staff_code, name_kh, user_id) values (?, ?, 'គ្រូ', ?)")
                .param(school).param(code).param(userId).update();
        long id = jdbc.sql("select id from staff where staff_code = ?").param(code).query(Long.class).single();
        jdbc.sql("insert into school_staff (school_id, staff_id, position, start_date) values (?, ?, 'TEACHER', ?)")
                .param(school).param(id).param(START.minusYears(1)).update();
        return id;
    }

    private String sheetUrl() {
        return "/api/v1/classes/" + classA + "/scores";
    }

    private byte[] template(Cookie who) throws Exception {
        return mvc.perform(get(sheetUrl() + "/import-template").param("assessmentPeriodId", String.valueOf(period))
                        .param("subjectId", String.valueOf(maths)).cookie(who))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", Matchers.startsWith("attachment")))
                .andReturn().getResponse().getContentAsByteArray();
    }

    /** Replaces data rows (row 1 = first student) of a workbook; {@code null} cells stay empty. */
    private static byte[] edit(byte[] xlsx, Map<Integer, String[]> rows) throws Exception {
        try (Workbook book = new XSSFWorkbook(new ByteArrayInputStream(xlsx));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = book.getSheetAt(0);
            for (Map.Entry<Integer, String[]> e : rows.entrySet()) {
                Row old = sheet.getRow(e.getKey());
                if (old != null) {
                    sheet.removeRow(old);
                }
                Row row = sheet.createRow(e.getKey());
                for (int c = 0; c < e.getValue().length; c++) {
                    if (e.getValue()[c] != null) {
                        row.createCell(c).setCellValue(e.getValue()[c]);
                    }
                }
            }
            book.write(out);
            return out.toByteArray();
        }
    }

    private static List<List<String>> read(byte[] xlsx, int columns) throws Exception {
        DataFormatter f = new DataFormatter();
        List<List<String>> out = new ArrayList<>();
        try (Workbook book = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            Sheet sheet = book.getSheetAt(0);
            for (int r = 0; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                List<String> values = new ArrayList<>();
                for (int c = 0; c < columns; c++) {
                    values.add(row == null || row.getCell(c) == null ? null : f.formatCellValue(row.getCell(c)));
                }
                out.add(values);
            }
        }
        return out;
    }

    private String upload(Cookie who, byte[] content) throws Exception {
        String body = mvc.perform(multipart("/api/v1/files/uploads").file(new MockMultipartFile("file", "scores.xlsx",
                        "application/octet-stream", content)).with(csrf()).cookie(who))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private ResultActions start(Cookie who, String fileId) throws Exception {
        return mvc.perform(post(sheetUrl() + "/import").with(csrf()).cookie(who)
                .header(HttpHeaders.ACCEPT_LANGUAGE, "en").contentType(MediaType.APPLICATION_JSON)
                .content("{\"fileId\":" + fileId + ",\"assessmentPeriodId\":" + period + ",\"subjectId\":" + maths + "}"));
    }

    /** Starts the import, runs the worker and returns the job as JSON. */
    private String importJob(Cookie who, byte[] content) throws Exception {
        String body = start(who, upload(who, content)).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        worker.runPending();
        return mvc.perform(get("/api/v1/jobs/" + JsonPath.read(body, "$.jobId")).cookie(who)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "en"))
                .andReturn().getResponse().getContentAsString();
    }

    private ResultActions save(String body) throws Exception {
        return mvc.perform(put(sheetUrl()).param("assessmentPeriodId", String.valueOf(period))
                .param("subjectId", String.valueOf(maths)).with(csrf()).cookie(homeroom)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions sheet() throws Exception {
        return mvc.perform(get(sheetUrl()).param("assessmentPeriodId", String.valueOf(period))
                .param("subjectId", String.valueOf(maths)).cookie(homeroom));
    }

    private int row(String code, List<List<String>> rows) {
        for (int r = 1; r < rows.size(); r++) {
            if (code.equals(rows.get(r).get(0))) {
                return r;
            }
        }
        throw new AssertionError("no row for " + code);
    }

    // req: release review CX-2-01 — a score saved while the import job reads its file is not overwritten
    @Test
    void aScoreSavedDuringTheImportIsKept() throws Exception {
        save("{\"scores\":[{\"enrollmentId\":" + enrollments.get(0) + ",\"score\":20}]}").andExpect(status().isOk());
        // the job reads the sheet (student 1 = 20) ...
        kh.sms.scores.application.ScoreService.ImportTarget target = new TransactionTemplate(transactions)
                .execute(s -> scoreService.importTarget(classA, period, maths));
        // ... the teacher corrects student 1 to 25 ...
        String version = JsonPath.read(sheet().andReturn().getResponse().getContentAsString(), "$.version").toString();
        save("{\"version\":" + version + ",\"scores\":[{\"enrollmentId\":" + enrollments.get(0) + ",\"score\":25}]}")
                .andExpect(status().isOk());
        // ... and the job writes its file, which only fills student 3
        long importer = jdbc.sql("select max(user_id) from user_roles where school_id = ?").param(school)
                .query(Long.class).single();
        new TransactionTemplate(transactions).executeWithoutResult(s -> scoreService.writeImport(target,
                List.of(new kh.sms.scores.application.ScoreService.Entry(enrollments.get(2), new java.math.BigDecimal("30"),
                        false)), importer, "IMPORT test"));
        sheet().andExpect(jsonPath("$.students[?(@.enrollmentId=='" + enrollments.get(0) + "')].score")
                        .value(Matchers.contains(25.0)))
                .andExpect(jsonPath("$.students[?(@.enrollmentId=='" + enrollments.get(2) + "')].score")
                        .value(Matchers.contains(30.0)));
    }

    @Test
    void theTemplateListsTheStudentsAndRoundTrips() throws Exception {
        save("{\"scores\":[{\"enrollmentId\":" + enrollments.get(0) + ",\"score\":42.5},{\"enrollmentId\":"
                + enrollments.get(1) + ",\"isAbsent\":true}]}").andExpect(status().isOk());

        byte[] template = template(homeroom);
        List<List<String>> rows = read(template, 4);
        assertThat(rows).hasSize(4);   // heading + the three students on the sheet (the leaver is not)
        assertThat(rows.get(0)).containsExactly("អត្តលេខសិស្ស / Student ID *", "ឈ្មោះ / Name", "ពិន្ទុ / Score",
                "អវត្តមាន (X) / Absent (X)");
        int first = row(codes.get(0), rows);
        assertThat(rows.get(first)).containsExactly(codes.get(0), "ដារា", "42.5", null);
        assertThat(rows.get(row(codes.get(1), rows))).containsExactly(codes.get(1), "សុខា", null, "X");
        int third = row(codes.get(2), rows);
        assertThat(rows.get(third)).containsExactly(codes.get(2), "វណ្ណា", null, null);

        // unchanged it imports and changes nothing
        assertThat(JsonPath.<String>read(importJob(homeroom, template), "$.status")).isEqualTo("SUCCEEDED");
        sheet().andExpect(jsonPath("$.students[?(@.enrollmentId=='" + enrollments.get(0) + "')].score")
                .value(Matchers.contains(42.5)));

        // the teacher fills the third student (Khmer digits) and corrects the first; the second stays absent
        byte[] filled = edit(template, Map.of(
                first, new String[] {codes.get(0), "ដារា", "៤៥", null},
                third, new String[] {codes.get(2), "វណ្ណា", "30,25", null}));
        String job = importJob(homeroom, filled);
        assertThat(JsonPath.<String>read(job, "$.status")).isEqualTo("SUCCEEDED");
        assertThat(JsonPath.<Integer>read(job, "$.result.rows")).isEqualTo(3);
        assertThat(JsonPath.<Integer>read(job, "$.result.scores")).isEqualTo(2);
        assertThat(JsonPath.<Integer>read(job, "$.result.absent")).isEqualTo(1);
        sheet().andExpect(jsonPath("$.entered").value(2))
                .andExpect(jsonPath("$.absent").value(1))
                .andExpect(jsonPath("$.students[?(@.enrollmentId=='" + enrollments.get(0) + "')].score")
                        .value(Matchers.contains(45.0)))
                .andExpect(jsonPath("$.students[?(@.enrollmentId=='" + enrollments.get(2) + "')].score")
                        .value(Matchers.contains(30.25)));
        // a correction made by import is audited with the job as the reason
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'score_sheets' and action = 'UPDATE' "
                + "and school_id = ? and reason like 'IMPORT job%'").param(school).query(Long.class).single())
                .isEqualTo(1);
    }

    @Test
    void anyBadRowImportsNothingAndComesBackInTheReport() throws Exception {
        byte[] template = template(homeroom);
        List<List<String>> rows = read(template, 4);
        byte[] bad = edit(template, Map.of(
                row(codes.get(0), rows), new String[] {codes.get(0), null, "51", null},          // over the max
                row(codes.get(1), rows), new String[] {codes.get(1), null, "7.125", null},       // 3 decimals
                row(codes.get(2), rows), new String[] {codes.get(2), null, "12", "X"},           // score + absent
                4, new String[] {"NOT-IN-CLASS", null, "10", null},                             // unknown student
                5, new String[] {codes.get(0), null, "abc", null},                              // not a number
                6, new String[] {codes.get(1), null, "8", null}));                              // repeated
        String job = importJob(homeroom, bad);
        assertThat(JsonPath.<String>read(job, "$.status")).isEqualTo("FAILED");
        assertThat(JsonPath.<String>read(job, "$.error.code")).isEqualTo("IMPORT_ROW_ERRORS");
        assertThat(JsonPath.<String>read(job, "$.error.message")).startsWith("6 rows have errors");
        String reportId = JsonPath.read(job, "$.resultFileId");
        assertThat(reportId).isNotNull();
        sheet().andExpect(jsonPath("$.entered").value(0)).andExpect(jsonPath("$.version").doesNotExist());

        String link = JsonPath.read(mvc.perform(get("/api/v1/files/" + reportId).cookie(homeroom))
                .andReturn().getResponse().getContentAsString(), "$.downloadUrl");
        List<List<String>> report = read(mvc.perform(get(link).cookie(homeroom)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray(), 5);
        for (int r = 1; r <= 6; r++) {
            assertThat(report.get(r).get(4)).as("errors of row %d", r + 1).isNotBlank();
        }
        assertThat(report.get(1).get(4)).contains("50");
    }

    @Test
    void locksOtherTeachersAndOtherFilesAreRefused() throws Exception {
        byte[] template = template(homeroom);
        // a teacher who does not teach maths in 7A may not import it
        start(otherTeacher, upload(otherTeacher, template)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_ASSIGNED_TO_SUBJECT"));
        // someone else's upload
        start(homeroom, upload(director, template)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("fileId"));
        // a file that is not this template
        byte[] staffTemplate = mvc.perform(get("/api/v1/staff/import-template").cookie(director))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(JsonPath.<String>read(importJob(director, staffTemplate), "$.error.code"))
                .isEqualTo("IMPORT_TEMPLATE_INVALID");

        // locked after the job was queued: the job refuses
        String queued = JsonPath.read(start(homeroom, upload(homeroom, edit(template, Map.of(
                1, new String[] {codes.get(0), null, "10", null})))).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString(), "$.jobId");
        mvc.perform(post("/api/v1/schools/" + school + "/assessment-periods/" + period + "/lock").with(csrf())
                .cookie(director).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk());
        worker.runPending();
        mvc.perform(get("/api/v1/jobs/" + queued).cookie(homeroom).header(HttpHeaders.ACCEPT_LANGUAGE, "en"))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.error.code").value("PERIOD_LOCKED"))
                .andExpect(jsonPath("$.error.message").value(Matchers.endsWith("is locked. Scores can no longer be changed.")));
        // … and once locked the import does not start at all
        start(homeroom, upload(homeroom, template)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PERIOD_LOCKED"));
        sheet().andExpect(jsonPath("$.entered").value(0)).andExpect(jsonPath("$.resultFileId").doesNotExist());
        mvc.perform(get("/api/v1/jobs/" + queued).cookie(homeroom)).andExpect(jsonPath("$.id", notNullValue()));
    }
}
