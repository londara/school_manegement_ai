package kh.sms.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;
import kh.sms.auth.infrastructure.AccountRepository;
import kh.sms.auth.infrastructure.AccountRepository.LoginRow;
import kh.sms.auth.infrastructure.LoginHistoryRepository;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.redis.FastStore;
import kh.sms.shared.security.SecurityProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 로그인 시 비밀번호 해시는 트랜잭션 밖에서 검사한다.
 * The slow password hash is checked with no transaction (and so no database connection) open, while every read
 * and write still runs inside one (S3-T11: a burst of logins exhausted the connection pool).
 */
// req: FR-AUTH-001, FR-AUTH-002, NFR-PERF-02, NFR-SCALE-02
class LoginServiceTest {

    /** Counts transactions and tells whether one is open. */
    static final class FlagTransactions implements PlatformTransactionManager {
        boolean open;
        int started;

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            open = true;
            started++;
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            open = false;
        }

        @Override
        public void rollback(TransactionStatus status) {
            open = false;
        }
    }

    private final AccountRepository accounts = mock(AccountRepository.class);
    private final LoginHistoryRepository history = mock(LoginHistoryRepository.class);
    private final PasswordEncoder passwords = mock(PasswordEncoder.class);
    private final FastStore store = mock(FastStore.class);
    private final SecurityProperties props = mock(SecurityProperties.class);
    private final FlagTransactions transactions = new FlagTransactions();
    private boolean hashedInTransaction;
    private boolean wroteOutsideTransaction;
    private boolean unlocked = true;
    private LoginService service;

    @BeforeEach
    void setUp() {
        when(props.lockout()).thenReturn(new SecurityProperties.Lockout(5, Duration.ofMinutes(15)));
        when(passwords.encode(anyString())).thenReturn("dummy");
        when(passwords.matches(anyString(), anyString())).thenAnswer(call -> {
            hashedInTransaction |= transactions.open;
            return "right".equals(call.getArgument(0));
        });
        doAnswer(call -> {
            wroteOutsideTransaction |= !transactions.open;
            return null;
        }).when(history).record(any(), anyString(), anyBoolean(), any(), any(), any());
        when(accounts.recordSuccess(anyLong(), any())).thenAnswer(call -> {
            wroteOutsideTransaction |= !transactions.open;
            return unlocked;
        });
        doAnswer(call -> {
            wroteOutsideTransaction |= !transactions.open;
            return null;
        }).when(accounts).recordFailure(anyLong(), anyInt(), any());
        service = new LoginService(accounts, history, passwords, store, props, new TransactionTemplate(transactions));
    }

    private void account() {
        when(accounts.findLogin("teacher")).thenAnswer(call -> {
            wroteOutsideTransaction |= !transactions.open;
            return Optional.of(new LoginRow(7L, "hash", true, 0, null, null));
        });
    }

    @Test
    void successHashesOutsideAnyTransaction() {
        account();
        LoginService.Outcome outcome = service.login("teacher", "right", "10.0.0.1", "k6");

        assertThat(outcome.success()).isTrue();
        assertThat(outcome.userId()).isEqualTo(7L);
        assertThat(hashedInTransaction).isFalse();
        assertThat(wroteOutsideTransaction).isFalse();
        assertThat(transactions.open).isFalse();
        assertThat(transactions.started).isEqualTo(2);       // read, then write
        verify(accounts).recordSuccess(eq(7L), any());
        verify(history).record(eq(7L), eq("teacher"), eq(true), isNull(), eq("10.0.0.1"), eq("k6"));
    }

    @Test
    void wrongPasswordCountsTheFailureOutsideTheHash() {
        account();
        LoginService.Outcome outcome = service.login("teacher", "wrong", "10.0.0.1", "k6");

        assertThat(outcome.error()).isEqualTo(ErrorCode.INVALID_CREDENTIALS);
        assertThat(hashedInTransaction).isFalse();
        assertThat(wroteOutsideTransaction).isFalse();
        verify(accounts).recordFailure(eq(7L), eq(5), any());     // counted in the database (BR-055)
        verify(history).record(eq(7L), eq("teacher"), eq(false), eq("WRONG_PASSWORD"), any(), any());
    }

    @Test
    void aLockSetDuringTheHashIsNotClearedByTheRightPassword() {
        account();
        unlocked = false;                                          // wrong guesses locked the account meanwhile
        LoginService.Outcome outcome = service.login("teacher", "right", "10.0.0.1", "k6");

        assertThat(outcome.error()).isEqualTo(ErrorCode.ACCOUNT_LOCKED);
        verify(history).record(eq(7L), eq("teacher"), eq(false), eq("LOCKED"), any(), any());
    }

    @Test
    void unknownUserStillHashesOutsideAnyTransaction() {
        when(accounts.findLogin("nobody")).thenReturn(Optional.empty());
        when(store.increment(anyString(), any())).thenReturn(1L);
        LoginService.Outcome outcome = service.login("nobody", "x", "10.0.0.1", "k6");

        assertThat(outcome.error()).isEqualTo(ErrorCode.INVALID_CREDENTIALS);
        assertThat(hashedInTransaction).isFalse();
        assertThat(wroteOutsideTransaction).isFalse();
        verify(passwords).matches("x", "dummy");
        verify(history).record(isNull(), eq("nobody"), eq(false), eq("UNKNOWN_USER"), any(), any());
    }
}
