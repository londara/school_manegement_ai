package kh.sms.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import kh.sms.auth.security.SessionCookies;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * API 문서: 켜면 공개 경로로 제공, 기본은 꺼짐.
 * API documentation: served when switched on (no login needed), absent by default.
 */
// req: NFR-OPS-DOC, API §1–3 (documentation), ADR-004 (not exposed unless switched on)
class OpenApiIntegrationTest {

    @Test
    void cookieNameMatchesTheLoginCookie() {
        assertThat(OpenApiConfig.ACCESS_COOKIE).isEqualTo(SessionCookies.ACCESS);
    }

    @Nested
    @SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
    @AutoConfigureMockMvc
    @ActiveProfiles("test")
    class WhenSwitchedOn {

        @Autowired
        private MockMvc mvc;

        @Test
        void documentListsTheApiWithTagsAndLoginSchemes() throws Exception {
            mvc.perform(get("/v3/api-docs"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.info.title").value("School Management System API"))
                    .andExpect(jsonPath("$.paths['/api/v1/students/{studentId}']").exists())
                    .andExpect(jsonPath("$.paths['/api/v1/schools/{schoolId}/classes']").exists())
                    .andExpect(jsonPath("$.paths['/api/v1/auth/login']").exists())
                    .andExpect(jsonPath("$.components.securitySchemes.sessionCookie.name").value("__Host-sms_at"))
                    .andExpect(jsonPath("$.components.securitySchemes.csrfHeader.name").value("X-XSRF-TOKEN"))
                    .andExpect(jsonPath("$.tags[?(@.name == '09 Students and guardians')]").exists())
                    // only the API, never the actuator or error endpoints
                    .andExpect(content().string(org.hamcrest.Matchers.not(containsString("/actuator"))));
        }

        @Test
        void swaggerUiPageIsServed() throws Exception {
            mvc.perform(get("/swagger-ui/index.html"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("swagger-ui")));
        }
    }

    @Nested
    @SpringBootTest
    @AutoConfigureMockMvc
    @ActiveProfiles("test")
    class ByDefault {

        @Autowired
        private MockMvc mvc;

        @Test
        void documentationIsOff() throws Exception {
            mvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
            mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
        }
    }
}
