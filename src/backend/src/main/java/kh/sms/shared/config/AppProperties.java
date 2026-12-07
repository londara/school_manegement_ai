package kh.sms.shared.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 애플리케이션 고유 설정 ({@code app.*}).
 * Application-specific settings ({@code app.*}).
 *
 * @param process which process type this instance runs (api or worker)
 * @param errors  settings for RFC 9457 error responses
 */
// req: architecture-overview §1 (api / worker), API §2.3
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        @DefaultValue("API") ProcessType process,
        @DefaultValue Errors errors) {

    /**
     * 프로세스 유형.
     * Process type of this instance.
     */
    public enum ProcessType {
        /** HTTP API process. */
        API,
        /** Background job process. */
        WORKER
    }

    /**
     * 오류 응답 설정.
     * Error response settings.
     *
     * @param typeBase base URI for the {@code type} field of problem details
     */
    public record Errors(@DefaultValue("https://school-sms.kh/errors/") String typeBase) {
    }
}
