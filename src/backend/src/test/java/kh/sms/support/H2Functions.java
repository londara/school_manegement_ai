package kh.sms.support;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * H2 테스트용 함수 (PostgreSQL 함수 대체).
 * Stand-ins for PostgreSQL functions the app calls, for the H2 test database (no row-level security there, so
 * no visibility check either). Registered with {@code CREATE ALIAS} in the H2 migration copies.
 */
// req: S5-T05 (V74 app_homeroom_name)
public final class H2Functions {

    private H2Functions() {
    }

    /**
     * 담임 교사 이름.
     * Name of the class's homeroom teacher, or {@code null}.
     *
     * @param connection H2 connection
     * @param classId    class
     * @return the name
     * @throws SQLException on a database error
     */
    public static String homeroomName(Connection connection, Long classId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "select st.name_kh from classes c join staff st on st.id = c.homeroom_staff_id where c.id = ?")) {
            ps.setLong(1, classId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }
}
