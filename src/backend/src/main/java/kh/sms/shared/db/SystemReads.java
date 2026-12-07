package kh.sms.shared.db;

import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 전국 범위의 짧은 읽기 (별도 읽기 전용 트랜잭션).
 * Runs a small read with nationwide database scope in its own read-only transaction.
 *
 * <p>{@link SystemScope} only takes effect when a transaction begins (the scope is passed to PostgreSQL in
 * {@code doBegin}), so inside a user's transaction it would change nothing. This helper starts a new
 * transaction so row-level security sees system scope. Use it only for narrow, audited lookups that must
 * cross schools and return the minimum (for example "ID of the staff member with this code" for a transfer),
 * never to load records for a user.
 */
// req: ADR-004 §2.2 #1, ADR-007, API-STF-05
@Component
public class SystemReads {

    private final TransactionTemplate template;

    /**
     * 생성자.
     * Creates the helper.
     *
     * @param transactions transaction manager
     */
    public SystemReads(PlatformTransactionManager transactions) {
        this.template = new TransactionTemplate(transactions);
        this.template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.template.setReadOnly(true);
    }

    /**
     * 전국 범위로 읽는다.
     * Runs the read with system scope.
     *
     * @param read the read
     * @param <T>  result type
     * @return the result
     */
    // req: ADR-007
    public <T> T read(Supplier<T> read) {
        return SystemScope.run(() -> template.execute(status -> read.get()));
    }
}
