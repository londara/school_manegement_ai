package kh.sms.shared.db;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 트랜잭션이 끝난 뒤에 할 일 (캐시 삭제 등).
 * Work that must wait for the current transaction to end, such as dropping a cache entry.
 *
 * <p>Evicting before the commit lets a concurrent read put the old value back; the same "register a
 * synchronization, or run now when there is no transaction" block was written by hand in several services (review
 * NT-04). Without an active transaction the work runs at once.
 */
// req: NT-04
public final class AfterCommit {

    private AfterCommit() {
    }

    /**
     * 커밋 후 실행 (트랜잭션이 없으면 즉시).
     * Runs the work after the current transaction commits; at once when there is none. Nothing runs on a rollback.
     *
     * @param work the work
     */
    public static void run(Runnable work) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            work.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                work.run();
            }
        });
    }

    /**
     * 롤백(또는 알 수 없는 결과) 후 실행. 트랜잭션이 없으면 아무것도 하지 않는다.
     * Runs the work when the current transaction ends without a commit (rolled back or unknown). Does nothing when
     * there is no transaction.
     *
     * @param work the work
     */
    public static void unlessCommitted(Runnable work) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    work.run();
                }
            }
        });
    }
}
