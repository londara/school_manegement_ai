package kh.sms.auth.application;

import kh.sms.auth.infrastructure.AccountRepository;
import kh.sms.shared.db.SystemScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 첫 슈퍼 관리자 생성 (슈퍼 관리자가 없고 환경 변수가 있을 때만, 1회).
 * Creates the first super admin once, when none exists and the operator set
 * {@code APP_BOOTSTRAP_ADMIN_USERNAME} / {@code APP_BOOTSTRAP_ADMIN_PASSWORD}.
 *
 * <p>The account must change its password at first login (BR-054). The password is never logged.
 */
// req: FR-ADM-001 (super admin onboards schools), BR-054
@Component
public class BootstrapAdmin implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(BootstrapAdmin.class);

    private final JdbcClient jdbc;
    private final AccountRepository accounts;
    private final PasswordEncoder passwords;
    private final TransactionTemplate tx;
    private final String username;
    private final String password;

    /**
     * 생성자.
     * Creates the runner.
     *
     * @param jdbc      JDBC client
     * @param accounts  accounts
     * @param passwords password encoder
     * @param tx        transaction template
     * @param username  bootstrap username (empty = do nothing)
     * @param password  bootstrap password (empty = do nothing)
     */
    public BootstrapAdmin(JdbcClient jdbc, AccountRepository accounts, PasswordEncoder passwords,
            TransactionTemplate tx,
            @Value("${app.bootstrap.admin-username:}") String username,
            @Value("${app.bootstrap.admin-password:}") String password) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.passwords = passwords;
        this.tx = tx;
        this.username = username;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (username.isBlank() || password.isBlank()) {
            return;
        }
        SystemScope.run(() -> tx.execute(status -> {
            int admins = jdbc.sql("""
                    select count(*) from user_roles ur join roles r on r.id = ur.role_id
                    where r.code = 'SUPER_ADMIN'""").query(Integer.class).single();
            if (admins > 0 || accounts.usernameTaken(username)) {
                return null;
            }
            long id = accounts.insert(username, passwords.encode(password), "Super admin", null, null, "km", null);
            jdbc.sql("insert into user_roles (user_id, role_id, scope_type) values (?, 1, 'SYSTEM')").param(id).update();
            LOG.info("Bootstrap super admin created: userId={}", id);
            return null;
        }));
    }
}
