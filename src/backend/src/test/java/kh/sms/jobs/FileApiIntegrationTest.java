package kh.sms.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import kh.sms.shared.redis.InMemoryFastStore;
import kh.sms.support.TestAccounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 파일 업로드·다운로드 API 통합 테스트.
 * Files: Excel upload checks, owner-only signed download links (API-JOB-02/03).
 */
// req: S2-T03, API-JOB-02, API-JOB-03, NFR-SEC-INPUT, A.12
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FileApiIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private InMemoryFastStore store;
    @Autowired
    private FileLinks links;

    private Cookie owner;
    private Cookie other;
    private long ownerId;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        TestAccounts data = new TestAccounts(jdbc, passwords);
        long school = data.school(data.district());
        String a = TestAccounts.unique("fileowner");
        String b = TestAccounts.unique("fileother");
        ownerId = data.user(a, false, "SCHOOL_ADMIN", "SCHOOL", school);
        data.user(b, false, "SCHOOL_ADMIN", "SCHOOL", school);
        owner = TestAccounts.cookies(mvc, a)[0];
        other = TestAccounts.cookies(mvc, b)[0];
    }

    /** Smallest zip that looks like an .xlsx (plus optional extra entries). */
    static byte[] xlsx(String... extraEntries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String name : new String[] {"[Content_Types].xml", "xl/workbook.xml"}) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write("<x/>".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            for (String name : extraEntries) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(1);
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private String upload(Cookie who, String name, byte[] content) throws Exception {
        return mvc.perform(multipart("/api/v1/files/uploads").file(new MockMultipartFile("file", name,
                        "application/octet-stream", content)).with(csrf()).cookie(who))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.purpose").value("IMPORT_UPLOAD"))
                .andReturn().getResponse().getContentAsString().replaceAll(".*\"id\":\"(\\d+)\".*", "$1");
    }

    @Test
    void ownerUploadsAndDownloadsThroughASignedLink() throws Exception {
        byte[] content = xlsx();
        String id = upload(owner, "សិស្ស ថ្នាក់ទី៧.xlsx", content);

        String link = mvc.perform(get("/api/v1/files/" + id).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.file.fileName").value("សិស្ស ថ្នាក់ទី៧.xlsx"))
                .andExpect(jsonPath("$.file.sizeBytes").value(content.length))
                .andReturn().getResponse().getContentAsString().replaceAll(".*\"downloadUrl\":\"([^\"]+)\".*", "$1")
                .replace("\\u0026", "&");

        byte[] body = mvc.perform(get(link).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(body).isEqualTo(content);

        // another user: neither the link nor the owner's signed URL work (404, no hint)
        mvc.perform(get("/api/v1/files/" + id).cookie(other)).andExpect(status().isNotFound());
        mvc.perform(get(link).cookie(other)).andExpect(status().isNotFound());
        // tampered signature
        mvc.perform(get(link.replaceAll("signature=.*", "signature=AAAA")).cookie(owner))
                .andExpect(status().isNotFound());
    }

    @Test
    void expiredLinkAnswers410() throws Exception {
        String id = upload(owner, "list.xlsx", xlsx());
        Instant past = Instant.now().minusSeconds(60);
        String sig = links.sign(Long.parseLong(id), ownerId, past);
        mvc.perform(get("/api/v1/files/" + id + "/content").param("expires", String.valueOf(past.getEpochSecond()))
                        .param("signature", sig).cookie(owner))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("FILE_LINK_EXPIRED"));
    }

    @Test
    void onlyRealXlsxFilesAreAccepted() throws Exception {
        String url = "/api/v1/files/uploads";
        // wrong extension
        mvc.perform(multipart(url).file(new MockMultipartFile("file", "list.csv", "text/csv", "a,b".getBytes()))
                        .with(csrf()).cookie(owner))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_FILE_TYPE"));
        // right name, wrong content
        mvc.perform(multipart(url).file(new MockMultipartFile("file", "list.xlsx", "x", "not a zip".getBytes()))
                        .with(csrf()).cookie(owner))
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_FILE_TYPE"));
        // a zip that is not a workbook
        ByteArrayOutputStream plainZip = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(plainZip)) {
            zip.putNextEntry(new ZipEntry("readme.txt"));
            zip.closeEntry();
        }
        mvc.perform(multipart(url).file(new MockMultipartFile("file", "list.xlsx", "x", plainZip.toByteArray()))
                        .with(csrf()).cookie(owner))
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_FILE_TYPE"));
        // macros and path tricks are rejected
        for (String evil : new String[] {"xl/vbaProject.bin", "../../etc/passwd"}) {
            mvc.perform(multipart(url).file(new MockMultipartFile("file", "list.xlsx", "x", xlsx(evil)))
                            .with(csrf()).cookie(owner))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("FILE_REJECTED"));
        }
        // larger than 10 MB
        mvc.perform(multipart(url).file(new MockMultipartFile("file", "big.xlsx", "x", new byte[10 * 1024 * 1024 + 1]))
                        .with(csrf()).cookie(owner).header("Accept-Language", "en"))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.code").value("FILE_TOO_LARGE"))
                .andExpect(jsonPath("$.detail").value("The file is too large. Maximum size is 10 MB."));
    }

    @Test
    void uploadNeedsLoginAndCsrf() throws Exception {
        mvc.perform(multipart("/api/v1/files/uploads").file(new MockMultipartFile("file", "a.xlsx", "x", xlsx()))
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
        mvc.perform(multipart("/api/v1/files/uploads").file(new MockMultipartFile("file", "a.xlsx", "x", xlsx()))
                        .cookie(owner))
                .andExpect(status().isForbidden());
    }
}
