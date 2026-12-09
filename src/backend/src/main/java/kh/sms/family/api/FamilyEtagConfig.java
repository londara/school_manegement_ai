package kh.sms.family.api;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

/**
 * 보호자 화면 ETag.
 * ETag / 304 for the parent and student screens: the answer is still built (it is small and mostly cached), but
 * an unchanged one is not sent again — this saves mobile data, which is what parents on prepaid phones pay for.
 * Only {@code /api/v1/me/children/**} and {@code /api/v1/me/student}: other answers are larger or already
 * {@code no-store}.
 */
// req: API-PAR-01..05, NFR-PERF (mobile data)
@Configuration
public class FamilyEtagConfig {

    /**
     * ETag 필터 등록.
     * Registers the ETag filter for the family endpoints.
     *
     * @return the registration
     */
    // req: API-PAR-01..05
    @Bean
    public FilterRegistrationBean<ShallowEtagHeaderFilter> familyEtagFilter() {
        FilterRegistrationBean<ShallowEtagHeaderFilter> bean = new FilterRegistrationBean<>(
                new ShallowEtagHeaderFilter());
        bean.addUrlPatterns("/api/v1/me/children/*", "/api/v1/me/student");
        bean.setName("familyEtagFilter");
        return bean;
    }
}
