package kh.sms.shared.i18n;

import java.util.List;
import java.util.Locale;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver;

/**
 * 요청 언어 결정: {@code Accept-Language} 기준, 기본 크메르어.
 * Picks the request language from {@code Accept-Language}; Khmer is the default.
 */
// req: API §2 (Accept-Language km default / en), NFR-USE-01
@Configuration(proxyBeanMethods = false)
public class LocaleConfig {

    /** English locale. */
    public static final Locale ENGLISH = Locale.ENGLISH;

    /**
     * 크메르어·영어만 지원하는 로케일 해석기.
     * Locale resolver that supports only Khmer and English.
     *
     * @return the locale resolver
     */
    // req: API §2
    @Bean
    public LocaleResolver localeResolver() {
        AcceptHeaderLocaleResolver resolver = new AcceptHeaderLocaleResolver();
        resolver.setSupportedLocales(List.of(KhmerDigits.KHMER, ENGLISH));
        resolver.setDefaultLocale(KhmerDigits.KHMER);
        return resolver;
    }
}
