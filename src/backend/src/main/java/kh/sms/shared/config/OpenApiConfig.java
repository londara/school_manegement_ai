package kh.sms.shared.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * API 문서 (OpenAPI 3 / Swagger UI). 기본은 꺼짐, local 프로필에서만 켬.
 * API documentation (OpenAPI 3 + Swagger UI, springdoc). Off by default; the {@code local} profile turns it on
 * ({@code springdoc.api-docs.enabled}, {@code springdoc.swagger-ui.enabled}). It is never exposed publicly: the
 * ingress routes only {@code /api} to the backend, and production keeps both switches off (ADR-004).
 *
 * <p>Logging in from Swagger UI: call {@code POST /api/v1/auth/login}; the browser keeps the HttpOnly session
 * cookie and sends it with every "Try it out". Swagger UI copies the {@code XSRF-TOKEN} cookie into the
 * {@code X-XSRF-TOKEN} header itself ({@code springdoc.swagger-ui.csrf.enabled}).
 */
// req: NFR-OPS-DOC, API §1–3 (contract-first documentation), ADR-006 #4–5 (cookies + CSRF), ADR-004 (no public exposure)
@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

    static final String COOKIE_AUTH = "sessionCookie";
    static final String BEARER_AUTH = "bearerToken";
    static final String CSRF = "csrfHeader";
    /** Name of the access-token cookie (same as {@code SessionCookies.ACCESS}; a test keeps them equal). */
    static final String ACCESS_COOKIE = "__Host-sms_at";

    /**
     * 문서 머리말과 인증 방식.
     * Document header and the two ways to authenticate.
     *
     * @return the OpenAPI model
     */
    @Bean
    public OpenAPI schoolManagementOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("School Management System API")
                        .version("v1")
                        .description("""
                                REST API for the school management system for Cambodian public schools.

                                **Log in:** `GET /api/v1/auth/csrf`, then `POST /api/v1/auth/login` with
                                `{"username": "...", "password": "..."}`. The session cookie is kept by the browser;
                                Swagger UI adds the CSRF header to changes by itself.

                                **Errors** are `application/problem+json` (RFC 9457) with a catalog `code`, a message in
                                the `Accept-Language` language (`km` or `en`), a `requestId` and field `errors[]`.

                                **Lists** use keyset paging: `?cursor=&limit=` → `{items, page: {nextCursor, hasMore}}`.
                                **Updates** need the `version` you read (`409 VERSION_CONFLICT` otherwise).
                                Records outside your scope answer `404`.

                                Development and test environments only — never exposed in production.""")
                        .license(new License().name("Proprietary")))
                .servers(List.of(new Server().url("/").description("This server")))
                .components(new Components()
                        .addSecuritySchemes(COOKIE_AUTH, new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.COOKIE)
                                .name(ACCESS_COOKIE)
                                .description("Set by POST /api/v1/auth/login (HttpOnly). Browsers send it by themselves."))
                        .addSecuritySchemes(BEARER_AUTH, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("For non-browser clients; requests with this header need no CSRF token."))
                        .addSecuritySchemes(CSRF, new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .name("X-XSRF-TOKEN")
                                .description("Value of the XSRF-TOKEN cookie (GET /api/v1/auth/csrf); needed on POST, "
                                        + "PUT, PATCH and DELETE with the session cookie.")))
                .addSecurityItem(new SecurityRequirement().addList(COOKIE_AUTH).addList(CSRF))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH));
    }
}
