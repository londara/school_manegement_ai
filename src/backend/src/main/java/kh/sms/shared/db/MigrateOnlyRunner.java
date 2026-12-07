package kh.sms.shared.db;

import java.util.function.IntConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 마이그레이션만 하고 종료 ({@code migrate} 프로필).
 * In the {@code migrate} profile: Flyway has already run during startup, so this ends the process with
 * exit code 0. Helm runs it as a pre-install / pre-upgrade Job; a failed migration fails the Job and the
 * release stops before any new pod starts.
 */
// req: RA-1-04 (Sprint 1 retro), ADR-008 #8 — only the migration Job holds the owner password
@Component
@Profile("migrate")
public class MigrateOnlyRunner implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(MigrateOnlyRunner.class);

    private final ApplicationContext context;
    private final IntConsumer exit;

    /**
     * 생성자.
     * Creates the runner.
     *
     * @param context application context
     */
    @Autowired
    public MigrateOnlyRunner(ApplicationContext context) {
        this(context, System::exit);
    }

    MigrateOnlyRunner(ApplicationContext context, IntConsumer exit) {
        this.context = context;
        this.exit = exit;
    }

    @Override
    public void run(ApplicationArguments args) {
        LOG.info("Database migrations are up to date; exiting (migrate profile)");
        exit.accept(SpringApplication.exit(context, () -> 0));
    }
}
