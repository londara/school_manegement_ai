package kh.sms.shared.error;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import kh.sms.shared.web.RequestIds;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 오류 응답(RFC 9457 + 카탈로그 코드 + 크메르어/영어) 통합 테스트.
 * Integration test of error responses: RFC 9457 body, catalog codes, Khmer / English texts.
 */
// req: API §2.3, Appendix A (A.2–A.4, A.14, ERR-01..09), NFR-USE-05, NFR-SEC-INPUT
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ErrorHandlingIntegrationTest.TestController.class)
class ErrorHandlingIntegrationTest {

    /** MockMvc without a user (Spring Boot's auto-configured one). */
    @Autowired
    private MockMvc anonymous;

    @Autowired
    private org.springframework.web.context.WebApplicationContext context;

    /** MockMvc where every request comes from a logged-in user with a CSRF token. */
    private MockMvc mvc;

    @org.junit.jupiter.api.BeforeEach
    void loggedInMockMvc() {
        kh.sms.shared.security.CurrentUser user = new kh.sms.shared.security.CurrentUser(1L, "tester",
                java.util.List.of(), java.util.Set.of(), false, java.util.UUID.randomUUID());
        mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean(kh.sms.shared.web.RequestIdFilter.class))
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .defaultRequest(get("/")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                                .authentication(new kh.sms.shared.security.CurrentUserAuthentication(user)))
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                                .csrf()))
                .build();
    }

    @Test
    void anonymousRequestIsUnauthenticated() throws Exception {
        anonymous.perform(get("/test/conflict").header(HttpHeaders.ACCEPT_LANGUAGE, "en"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.detail").value("Please log in to continue."));
    }

    @Test
    void businessErrorInKhmerByDefault() throws Exception {
        mvc.perform(get("/test/conflict"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.type").value("https://school-sms.kh/errors/version-conflict"))
                .andExpect(jsonPath("$.title").value("មានអ្នកផ្សេងបានកែប្រែព័ត៌មាននេះ។ សូមផ្ទុកឡើងវិញ ហើយព្យាយាមម្តងទៀត។"))
                .andExpect(jsonPath("$.instance").value("/test/conflict"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    void businessErrorInEnglish() throws Exception {
        mvc.perform(get("/test/conflict").header(HttpHeaders.ACCEPT_LANGUAGE, "en"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Someone else changed this record. Please reload and try again."));
    }

    @Test
    void rateLimitedUsesKhmerDigitsAndRetryAfter() throws Exception {
        mvc.perform(get("/test/rate-limited"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "30"))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.detail").value(containsString("៣០")));
        mvc.perform(get("/test/rate-limited").header(HttpHeaders.ACCEPT_LANGUAGE, "en"))
                .andExpect(jsonPath("$.detail").value("Too many requests. Please wait 30 seconds and try again."));
    }

    @Test
    void unsupportedLanguageFallsBackToKhmer() throws Exception {
        mvc.perform(get("/test/conflict").header(HttpHeaders.ACCEPT_LANGUAGE, "fr"))
                .andExpect(jsonPath("$.detail").value(containsString("មានអ្នកផ្សេង")));
    }

    @Test
    void validationErrorsListEachField() throws Exception {
        mvc.perform(post("/test/form").header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"\",\"password\":\"abc\",\"email\":\"nope\",\"score\":51}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors", hasSize(4)))
                .andExpect(jsonPath("$.errors[?(@.field=='username')].code").value("REQUIRED"))
                .andExpect(jsonPath("$.errors[?(@.field=='username')].message").value("Username is required."))
                .andExpect(jsonPath("$.errors[?(@.field=='password')].code").value("TOO_SHORT"))
                .andExpect(jsonPath("$.errors[?(@.field=='password')].message")
                        .value("Password must have at least 8 characters."))
                .andExpect(jsonPath("$.errors[?(@.field=='email')].code").value("INVALID_EMAIL"))
                .andExpect(jsonPath("$.errors[?(@.field=='score')].code").value("MAX_EXCEEDED"))
                .andExpect(jsonPath("$.errors[?(@.field=='score')].message").value("Score must not be more than 50."));
    }

    @Test
    void validationMessagesInKhmerUseKhmerDigits() throws Exception {
        mvc.perform(post("/test/form")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"dara\",\"password\":\"abc\",\"email\":\"a@b.kh\",\"score\":1}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].message").value("ពាក្យសម្ងាត់ ត្រូវមានយ៉ាងហោចណាស់ ៨ តួអក្សរ។"));
    }

    @Test
    void unknownJsonFieldIsRejected() throws Exception {
        mvc.perform(post("/test/form").header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"dara\",\"password\":\"long-enough\",\"isAdmin\":true}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("isAdmin"))
                .andExpect(jsonPath("$.errors[0].code").value("UNKNOWN_FIELD"));
    }

    @Test
    void brokenJsonIsInvalidRequest() throws Exception {
        mvc.perform(post("/test/form").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void wrongMethodIsInvalidRequest() throws Exception {
        mvc.perform(post("/test/conflict"))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void unknownPathIsNotFound() throws Exception {
        mvc.perform(get("/api/v1/does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void unexpectedErrorHidesDetailsAndGivesRequestId() throws Exception {
        mvc.perform(get("/test/boom").header(RequestIds.HEADER, "trace-me-12345").header(HttpHeaders.ACCEPT_LANGUAGE, "en"))
                .andExpect(status().isInternalServerError())
                .andExpect(header().string(RequestIds.HEADER, "trace-me-12345"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.requestId").value("trace-me-12345"))
                .andExpect(jsonPath("$.detail").value(containsString("trace-me-12345")))
                .andExpect(content().string(not(containsString("IllegalStateException"))))
                .andExpect(content().string(not(containsString("secret-internal-detail"))));
    }

    // req: MN-05 (release review)
    @Test
    void aLostUniqueKeyRaceIsAConflictNotAServerError() throws Exception {
        mvc.perform(get("/test/duplicate").header(HttpHeaders.ACCEPT_LANGUAGE, "en"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andExpect(content().string(not(containsString("secret-row-value"))));
    }

    /** 테스트용 컨트롤러. Test-only controller that raises each kind of error. */
    @RestController
    static class TestController {

        @GetMapping("/test/conflict")
        String conflict() {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }

        @GetMapping("/test/rate-limited")
        String rateLimited() {
            throw ApiException.rateLimited(30);
        }

        @GetMapping("/test/duplicate")
        String duplicate() {
            throw new org.springframework.dao.DuplicateKeyException("duplicate key value (name)=(secret-row-value)");
        }

        @GetMapping("/test/boom")
        String boom() {
            throw new IllegalStateException("secret-internal-detail");
        }

        @PostMapping("/test/form")
        Map<String, String> form(@Valid @RequestBody Form form) {
            return Map.of("ok", form.username());
        }
    }

    /** 검증용 요청 본문. Request body with validation rules. */
    record Form(
            @NotBlank String username,
            @NotBlank @Size(min = 8, max = 100) String password,
            @Email String email,
            @Max(50) Integer score) {
    }
}
