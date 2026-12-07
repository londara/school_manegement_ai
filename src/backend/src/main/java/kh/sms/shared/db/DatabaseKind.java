package kh.sms.shared.db;

import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

/**
 * 연결된 데이터베이스 종류 (PostgreSQL 또는 H2 테스트).
 * Which database the app runs on: PostgreSQL (real) or H2 (unit tests).
 *
 * <p>PostgreSQL-only features (row-level security settings, jsonb casts, advisory locks)
 * are switched off on H2 (TEST-PLAN §2).
 */
// req: CONST-TECH-04, ADR-003
@Component
public class DatabaseKind {

    private final boolean postgres;

    /**
     * 생성자: 시작 시 한 번 확인한다.
     * Detects the database once at start-up.
     *
     * @param dataSource the data source
     * @throws SQLException when the database cannot be reached
     */
    public DatabaseKind(DataSource dataSource) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            this.postgres = c.getMetaData().getDatabaseProductName().toLowerCase(java.util.Locale.ROOT)
                    .contains("postgres");
        }
    }

    /**
     * PostgreSQL 인지.
     * Tells whether the database is PostgreSQL.
     *
     * @return {@code true} for PostgreSQL
     */
    public boolean postgres() {
        return postgres;
    }

    /**
     * JSON 매개변수 SQL 조각 (PostgreSQL: jsonb 형변환).
     * SQL placeholder for a JSON parameter ({@code cast(? as jsonb)} on PostgreSQL).
     *
     * @return the placeholder
     */
    public String jsonParam() {
        return postgres ? "cast(? as jsonb)" : "?";
    }
}
