package kh.sms.communication.telegram;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * 모의 Bot API 시작 차단 시험.
 * The mock Bot API starts only with the local or test profile (RA-6-06).
 */
// req: RA-6-06, ADR-010
class MockTelegramApiGuardTest {

    @Test
    void refusesToStartOnAServerProfile() {
        for (String[] profiles : new String[][] {{"api"}, {"worker"}, {}}) {
            MockEnvironment environment = new MockEnvironment();
            environment.setActiveProfiles(profiles);
            assertThatThrownBy(() -> new MockTelegramApi(null, environment))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("only allowed with the local or test profile");
        }
    }

    @Test
    void startsWithTheLocalOrTestProfile() {
        for (String[] profiles : new String[][] {{"api", "local"}, {"test"}}) {
            MockEnvironment environment = new MockEnvironment();
            environment.setActiveProfiles(profiles);
            assertThatCode(() -> new MockTelegramApi(null, environment)).doesNotThrowAnyException();
        }
    }
}
