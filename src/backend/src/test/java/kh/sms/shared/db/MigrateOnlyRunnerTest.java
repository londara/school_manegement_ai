package kh.sms.shared.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.context.support.StaticApplicationContext;

/**
 * 마이그레이션 전용 실행 테스트.
 * The migrate-only runner closes the context and exits with code 0.
 */
// req: RA-1-04, ADR-008 #8
class MigrateOnlyRunnerTest {

    @Test
    void exitsWithCodeZeroAfterStartup() {
        StaticApplicationContext context = new StaticApplicationContext();
        context.refresh();
        AtomicInteger code = new AtomicInteger(-1);
        new MigrateOnlyRunner(context, code::set).run(new DefaultApplicationArguments());
        assertThat(code).hasValue(0);
        assertThat(context.isActive()).isFalse();
    }
}
