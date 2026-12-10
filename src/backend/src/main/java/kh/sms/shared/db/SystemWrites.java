package kh.sms.shared.db;

import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 전국 범위의 쓰기 (별도 트랜잭션) — 서비스가 사용자 권한을 확인한 뒤에만.
 * Runs a write with nationwide database scope in its own transaction, for a change that crosses schools.
 *
 * <p>Row-level security lets a user write only rows of schools they can see. A few changes must touch rows of two
 * schools at once — accepting a transfer moves a student the receiving school cannot see yet, and rejecting one
 * gives the sending school back its enrollment (ADR-011). The service first checks the user's rights in the user's
 * own transaction (so RLS applies to that check), then runs the write here. The write re-checks its preconditions
 * with conditional updates, records the audit entries (the audit log still names the user) and must stay small.
 * Never use this to read or change records on a user's behalf without that check.
 */
// req: ADR-011, ADR-004 §2.2 #1, S7-T04
@Component
public class SystemWrites {

    private final TransactionTemplate template;

    /**
     * 생성자.
     * Creates the helper.
     *
     * @param transactions transaction manager
     */
    public SystemWrites(PlatformTransactionManager transactions) {
        this.template = new TransactionTemplate(transactions);
        this.template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * 전국 범위로 쓴다.
     * Runs the write with system scope in a new transaction.
     *
     * @param write the write
     * @param <T>   result type
     * @return the result
     */
    // req: ADR-011
    public <T> T write(Supplier<T> write) {
        return SystemScope.run(() -> template.execute(status -> write.get()));
    }
}
