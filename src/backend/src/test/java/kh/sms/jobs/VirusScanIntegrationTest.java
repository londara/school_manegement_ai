package kh.sms.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import kh.sms.shared.redis.InMemoryFastStore;
import kh.sms.support.FakeClamd;
import kh.sms.support.TestAccounts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 업로드 바이러스 검사 통합 테스트 (ClamAV 모드).
 * Uploads with the scanner on ({@code CLAMD} mode against a fake clamd): the EICAR test file is refused with
 * FILE_REJECTED and nothing is stored; a clean workbook is stored; no scanner answer means "busy", never an
 * unscanned file (RISK-022).
 */
// req: S3-T12, RISK-022, NFR-SEC-INPUT, A.12 FILE_REJECTED
@SpringBootTest(properties = "app.files.virus-scan.mode=CLAMD")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class VirusScanIntegrationTest {

    private static final FakeClamd CLAMD = start();

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private InMemoryFastStore store;

    private Cookie owner;
    private long ownerId;

    private static FakeClamd start() {
        try {
            return new FakeClamd();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void clamd(DynamicPropertyRegistry registry) {
        registry.add("app.files.virus-scan.host", () -> "127.0.0.1");
        registry.add("app.files.virus-scan.port", CLAMD::port);
        registry.add("app.files.virus-scan.timeout", () -> "3s");
    }

    @AfterAll
    static void stop() throws IOException {
        CLAMD.close();
    }

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        CLAMD.reply = null;
        TestAccounts data = new TestAccounts(jdbc, passwords);
        long school = data.school(data.district());
        String name = TestAccounts.unique("scanowner");
        ownerId = data.user(name, false, "SCHOOL_ADMIN", "SCHOOL", school);
        owner = TestAccounts.cookies(mvc, name)[0];
    }

    /** A valid-looking .xlsx; with {@code payload} as an extra entry, stored uncompressed. */
    private static byte[] workbook(byte[] payload) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.setLevel(Deflater.NO_COMPRESSION);
            for (String name : new String[] {"[Content_Types].xml", "xl/workbook.xml"}) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write("<x/>".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            if (payload != null) {
                zip.putNextEntry(new ZipEntry("xl/media/note.txt"));
                zip.write(payload);
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private long ownedFiles() {
        return jdbc.sql("select count(*) from files where owner_user_id = ?").param(ownerId).query(Long.class).single();
    }

    private org.springframework.test.web.servlet.ResultActions upload(byte[] content) throws Exception {
        return mvc.perform(multipart("/api/v1/files/uploads")
                .file(new MockMultipartFile("file", "list.xlsx", "application/octet-stream", content))
                .with(csrf()).cookie(owner).header("Accept-Language", "en"));
    }

    @Test
    void infectedUploadIsRefusedAndNotStored() throws Exception {
        int before = CLAMD.scans.get();
        upload(workbook(FakeClamd.EICAR))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("FILE_REJECTED"));

        assertThat(CLAMD.scans.get()).isEqualTo(before + 1);
        assertThat(ownedFiles()).isZero();
    }

    @Test
    void cleanUploadIsScannedAndStored() throws Exception {
        byte[] clean = workbook(null);
        upload(clean)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.purpose").value("IMPORT_UPLOAD"));

        assertThat(CLAMD.lastStream).isEqualTo(clean);
        assertThat(ownedFiles()).isEqualTo(1);
    }

    @Test
    void scannerErrorMeansBusyNotStored() throws Exception {
        CLAMD.reply = "INSTREAM size limit exceeded. ERROR";
        upload(workbook(null))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));

        assertThat(ownedFiles()).isZero();
    }
}
