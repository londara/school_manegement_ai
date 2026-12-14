package kh.sms.shared.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 커밋 후 / 롤백 후 작업.
 * Work after a commit, or after a rollback (reviews NT-04 and MN-01: the calculation lock is dropped when the
 * transaction that took it rolls back).
 */
// req: NT-04, MN-01
class AfterCommitTest {

    /** A transaction manager without a resource: enough to drive the synchronizations. */
    private static final class NoResourceTransactions extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }

    private final TransactionTemplate tx = new TransactionTemplate(new NoResourceTransactions());
    private final List<String> done = new ArrayList<>();

    @Test
    void workWaitsForTheCommitAndIsSkippedOnARollback() {
        tx.executeWithoutResult(s -> {
            AfterCommit.run(() -> done.add("committed"));
            AfterCommit.unlessCommitted(() -> done.add("rolled back"));
            assertThat(done).isEmpty();
        });
        assertThat(done).containsExactly("committed");

        done.clear();
        tx.executeWithoutResult(s -> {
            AfterCommit.run(() -> done.add("committed"));
            AfterCommit.unlessCommitted(() -> done.add("rolled back"));
            s.setRollbackOnly();
        });
        assertThat(done).containsExactly("rolled back");
    }

    @Test
    void withoutATransactionTheWorkRunsAtOnceAndNothingWaitsForARollback() {
        AfterCommit.run(() -> done.add("now"));
        AfterCommit.unlessCommitted(() -> done.add("never"));
        assertThat(done).containsExactly("now");
    }
}
