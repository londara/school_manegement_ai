package kh.sms.shared.db;

import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Set;
import java.util.stream.Collectors;
import kh.sms.shared.security.AccessScope;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionDefinition;

/**
 * 트랜잭션 시작 시 사용자 범위를 PostgreSQL 세션 변수로 넘긴다 (RLS용 {@code SET LOCAL}).
 * At the start of every transaction, passes the user's scope to PostgreSQL ({@code set_config(..., true)}
 * = {@code SET LOCAL}) so row-level security can check it (layer 3).
 *
 * <p>{@code SET LOCAL} ends with the transaction, which is safe with PgBouncer transaction pooling (ADR-003).
 * Settings: {@code app.user_id}, {@code app.scope} ({@code ALL} or empty),
 * {@code app.school_ids}, {@code app.district_ids}, {@code app.province_ids} (comma lists), {@code app.family}
 * ({@code 1} for a parent or student: their own family's rows, V73).
 */
// req: NFR-SEC-ACCESS (layer 3), ADR-004 §2.2 #1, ADR-003 #5
public class ScopedJpaTransactionManager extends JpaTransactionManager {

    private static final long serialVersionUID = 1L;

    private static final String SET_SCOPE = """
            select set_config('app.user_id', ?, true), set_config('app.scope', ?, true),
                   set_config('app.school_ids', ?, true), set_config('app.district_ids', ?, true),
                   set_config('app.province_ids', ?, true), set_config('app.family', ?, true)""";

    private final transient DatabaseKind databaseKind;

    /**
     * 생성자.
     * Creates the transaction manager.
     *
     * @param emf          entity manager factory
     * @param databaseKind database kind (scope is only set on PostgreSQL)
     */
    public ScopedJpaTransactionManager(EntityManagerFactory emf, DatabaseKind databaseKind) {
        super(emf);
        this.databaseKind = databaseKind;
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
        super.doBegin(transaction, definition);
        if (!databaseKind.postgres() || getDataSource() == null) {
            return;
        }
        Connection connection = DataSourceUtils.getConnection(getDataSource());
        String[] values = scopeValues();
        try (PreparedStatement ps = connection.prepareStatement(SET_SCOPE)) {
            for (int i = 0; i < values.length; i++) {
                ps.setString(i + 1, values[i]);
            }
            ps.execute();
        } catch (SQLException e) {
            throw new CannotCreateTransactionException("Could not set the database scope", e);
        }
    }

    /**
     * 현재 사용자(또는 시스템)의 범위 값.
     * Scope values of the current user (or system scope).
     *
     * @return user ID, scope flag, school IDs, district IDs, province IDs, family flag
     */
    static String[] scopeValues() {
        if (SystemScope.active()) {
            return new String[] {"", "ALL", "", "", "", ""};
        }
        CurrentUser user = CurrentUsers.find().orElse(null);
        if (user == null) {
            return new String[] {"", "", "", "", "", ""};
        }
        AccessScope scope = AccessScope.of(user.roles());
        return new String[] {
            Long.toString(user.userId()),
            scope.all() ? "ALL" : "",
            join(scope.schoolIds()),
            join(scope.districtIds()),
            join(scope.provinceIds()),
            // S5-T01: parents and students see their own family's rows (V73 family policies)
            user.hasRole("PARENT") || user.hasRole("STUDENT") ? "1" : ""
        };
    }

    private static String join(Set<Long> ids) {
        return ids.stream().sorted().map(String::valueOf).collect(Collectors.joining(","));
    }
}
