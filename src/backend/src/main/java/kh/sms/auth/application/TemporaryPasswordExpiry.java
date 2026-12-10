package kh.sms.auth.application;

import java.time.Clock;
import java.time.Instant;
import kh.sms.shared.security.SecurityProperties;
import org.springframework.stereotype.Component;

/**
 * 임시 비밀번호 만료 시각 계산.
 * Works out when a temporary password issued now stops working ({@code app.security.password.temporary-ttl},
 * default 72 h). Used wherever a temporary password is made: new staff, parent and student logins, and resets by
 * an administrator or a school.
 */
// req: S7-T03 (RA-5-06), FR-AUTH-003, BR-054
@Component
public class TemporaryPasswordExpiry {

    private final Clock clock;
    private final SecurityProperties properties;

    /**
     * 생성자.
     * Creates the rule.
     *
     * @param clock      clock
     * @param properties security settings
     */
    public TemporaryPasswordExpiry(Clock clock, SecurityProperties properties) {
        this.clock = clock;
        this.properties = properties;
    }

    /**
     * 지금 발급하는 임시 비밀번호의 만료 시각.
     * When a temporary password issued now stops working.
     *
     * @return the expiry
     */
    // req: RA-5-06
    public Instant fromNow() {
        return clock.instant().plus(properties.password().temporaryTtl());
    }
}
