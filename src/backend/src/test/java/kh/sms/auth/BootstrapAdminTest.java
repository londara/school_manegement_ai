package kh.sms.auth;

import static org.assertj.core.api.Assertions.assertThat;

import kh.sms.auth.application.BootstrapAdmin;
import kh.sms.auth.infrastructure.AccountRepository;
import kh.sms.support.TestAccounts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 첫 슈퍼 관리자: 환경 변수가 있고 슈퍼 관리자가 없을 때만 1회.
 * First super admin: created once, only when configured and none exists.
 */
// req: FR-ADM-001, BR-054
@SpringBootTest
@ActiveProfiles("test")
class BootstrapAdminTest {

    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private AccountRepository accounts;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private TransactionTemplate tx;

    private int superAdmins() {
        return jdbc.sql("select count(*) from user_roles ur join roles r on r.id = ur.role_id where r.code = 'SUPER_ADMIN'")
                .query(Integer.class).single();
    }

    private void run(String username, String password) {
        new BootstrapAdmin(jdbc, accounts, passwords, tx, username, password)
                .run(new DefaultApplicationArguments());
    }

    @Test
    void createsTheFirstSuperAdminOnlyOnce() {
        // Runs in one transaction that is rolled back, so other tests' super admins are untouched.
        tx.executeWithoutResult(status -> {
            jdbc.sql("delete from user_roles where role_id = 1").update();
            run("", "");
            assertThat(superAdmins()).isZero();

            String name = TestAccounts.unique("root");
            run(name, "Initial-Password-1");
            assertThat(superAdmins()).isEqualTo(1);
            assertThat(jdbc.sql("select must_change_password from users where username = ?").param(name)
                    .query(Boolean.class).single()).isTrue();

            String second = TestAccounts.unique("second");
            run(second, "Another-Password-1");
            assertThat(superAdmins()).isEqualTo(1);
            assertThat(accounts.usernameTaken(second)).isFalse();
            status.setRollbackOnly();
        });
    }
}
