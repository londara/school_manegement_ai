package kh.sms.auth.security;

import java.util.Set;
import kh.sms.shared.redis.FastStore;
import kh.sms.shared.web.IdempotencyFilter;
import kh.sms.shared.web.ProblemWriter;
import kh.sms.shared.web.RateLimiter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.util.matcher.RequestMatcher;
import tools.jackson.databind.json.JsonMapper;

/**
 * API 보안 체인: 상태 없음, JWT(쿠키/헤더), CSRF, 첫 로그인 강제, 요청 제한, 멱등성.
 * API security chain: stateless; JWT from cookie or header; CSRF double-submit for cookie clients;
 * first-login password change; per-user rate limit; idempotency keys.
 */
// req: NFR-SEC-AUTH, NFR-SEC-ACCESS, NFR-SEC-RATE, NFR-SCALE-03, ADR-006, ADR-007 #5
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class SecurityConfig {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    /** Requests with a Bearer header (Telegram bot, server clients) carry no cookies → no CSRF risk. */
    private static final RequestMatcher BEARER_REQUEST = request -> {
        String header = request.getHeader("Authorization");
        return header != null && header.startsWith("Bearer ");
    };

    /**
     * 보안 필터 체인.
     * The security filter chain.
     *
     * @param http      HTTP security builder
     * @param decoder   JWT decoder
     * @param converter JWT → current user
     * @param handlers  error handlers
     * @param problems  error writer
     * @param limiter   rate limiter
     * @param store     key-value store
     * @param json      JSON mapper
     * @return the chain
     * @throws Exception when the configuration fails
     */
    @Bean
    public SecurityFilterChain apiSecurity(HttpSecurity http, JwtDecoder decoder, CurrentUserConverter converter,
            SecurityProblemHandlers handlers, ProblemWriter problems, RateLimiter limiter, FastStore store,
            JsonMapper json) throws Exception {
        CookieCsrfTokenRepository csrfRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfRepository.setCookieCustomizer(c -> c.secure(true).sameSite("Lax").path("/"));

        PasswordChangeRequiredFilter passwordChange = new PasswordChangeRequiredFilter(problems);
        ApiRateLimitFilter rateLimit = new ApiRateLimitFilter(limiter, problems);

        // CSRF (ADR-006 #5, double-submit cookie). Registered by hand on purpose: Spring's resource-server
        // support silently skips CSRF for every request whose token the bearer resolver finds — and our
        // resolver also reads the session COOKIE, so the built-in setup protected nothing for logged-in
        // browsers (found in Sprint 2, S2-T03). Rule here: every unsafe method needs the token, except real
        // "Authorization: Bearer" clients (no cookies) and the Telegram webhook (own secret).
        CsrfFilter csrf = new CsrfFilter(csrfRepository);
        csrf.setRequestHandler(new CsrfTokenRequestAttributeHandler());
        csrf.setRequireCsrfProtectionMatcher(request -> !SAFE_METHODS.contains(request.getMethod())
                && !BEARER_REQUEST.matches(request)
                && !request.getRequestURI().startsWith("/api/v1/integrations/telegram/")
                // the mock Bot API (local / CI only; the controller does not exist elsewhere, ADR-010)
                && !request.getRequestURI().startsWith("/mock-telegram/"));
        csrf.setAccessDeniedHandler(handlers);

        http
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .csrf(AbstractHttpConfigurer::disable)
                .addFilterBefore(csrf, BearerTokenAuthenticationFilter.class)
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/**", "/error").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/refresh",
                                "/api/v1/auth/password-reset/request", "/api/v1/auth/password-reset/confirm")
                        .permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll()
                        // mock Bot API: exists only with app.telegram.mock.enabled (local, CI), else 404 (ADR-010)
                        .requestMatchers("/mock-telegram/**").permitAll()
                        // Telegram webhook: authenticated by its secret header in the controller (API-COM-08)
                        .requestMatchers(HttpMethod.POST, "/api/v1/integrations/telegram/webhook/*").permitAll()
                        // API documentation: only answers when springdoc is switched on (local / dev), else 404
                        .requestMatchers(HttpMethod.GET, "/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html",
                                "/swagger-ui/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o
                        .bearerTokenResolver(new CookieOrHeaderTokenResolver())
                        .authenticationEntryPoint(handlers)
                        .accessDeniedHandler(handlers)
                        .jwt(j -> j.decoder(decoder).jwtAuthenticationConverter(converter)))
                .exceptionHandling(e -> e.authenticationEntryPoint(handlers).accessDeniedHandler(handlers))
                .addFilterAfter(passwordChange, BearerTokenAuthenticationFilter.class)
                .addFilterAfter(rateLimit, PasswordChangeRequiredFilter.class)
                .addFilterAfter(new IdempotencyFilter(store, problems, json), ApiRateLimitFilter.class);
        return http.build();
    }
}
