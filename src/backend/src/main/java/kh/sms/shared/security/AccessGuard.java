package kh.sms.shared.security;

import java.util.List;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 권한·범위 검사 (3단계 중 1·2단계; 3단계는 PostgreSQL RLS).
 * Permission and scope checks — layers 1 and 2 of the three-layer model (layer 3 is PostgreSQL RLS).
 *
 * <p>Records outside the user's scope are reported as {@code NOT_FOUND}, never {@code FORBIDDEN},
 * so IDs cannot be probed (API §4, threat model TM-006).
 */
// req: NFR-SEC-ACCESS, API §4, ADR-004 §2.2 #1–2
@Component
public class AccessGuard {

    private final RoleCatalogService catalog;
    private final JdbcClient jdbc;

    /**
     * 생성자.
     * Creates the guard.
     *
     * @param catalog role catalog
     * @param jdbc    JDBC client
     */
    public AccessGuard(RoleCatalogService catalog, JdbcClient jdbc) {
        this.catalog = catalog;
        this.jdbc = jdbc;
    }

    /**
     * 권한이 없으면 FORBIDDEN.
     * Fails with {@code FORBIDDEN} unless the user has the permission.
     *
     * @param permission permission code
     * @return the current user
     */
    // req: API §4 layer 1
    public CurrentUser require(String permission) {
        CurrentUser user = CurrentUsers.require();
        if (!user.has(permission)) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        return user;
    }

    /**
     * 권한을 주는 역할들의 범위. 권한이 없으면 FORBIDDEN.
     * Scope of the roles that carry the permission; {@code FORBIDDEN} when no role has it.
     *
     * @param permission permission code
     * @return the scope
     */
    // req: API §4 layer 2
    public AccessScope scopeFor(String permission) {
        CurrentUser user = require(permission);
        RoleCatalog roles = catalog.load();
        List<RoleGrant> grants = user.roles().stream()
                .filter(g -> {
                    RoleCatalog.RoleInfo info = roles.get(g.roleCode());
                    return info != null && info.permissions().contains(permission);
                })
                .toList();
        return AccessScope.of(grants);
    }

    /**
     * 전국 범위 역할로 권한이 있어야 함 (전국 공통 데이터 쓰기).
     * Fails with {@code FORBIDDEN} unless a nationwide role (super admin, ministry) carries the permission.
     * Used for national data such as the calendar and curriculum, which a school-scoped role holding the same
     * permission code (for example a director's CALENDAR_MANAGE) must not change.
     *
     * @param permission permission code
     * @return the current user
     */
    // req: API §4 layer 2, FR-ADM-005..007 (national calendar and curriculum)
    public CurrentUser requireNationwide(String permission) {
        if (!scopeFor(permission).all()) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        return CurrentUsers.require();
    }

    /**
     * 사용자의 모든 역할 범위 (권한 무관).
     * Scope of all the user's roles, whatever the permission.
     *
     * @return the scope
     */
    // req: API §4 layer 2
    public AccessScope scopeOfAnyRole() {
        return AccessScope.of(CurrentUsers.require().roles());
    }

    /**
     * 학교가 권한 범위 밖이면 NOT_FOUND.
     * Fails with {@code NOT_FOUND} unless the school is inside the scope of the permission.
     *
     * @param permission permission code
     * @param schoolId   school ID
     */
    // req: NFR-SEC-ACCESS (404 outside scope)
    public void requireSchool(String permission, long schoolId) {
        requireSchoolInScope(scopeFor(permission), schoolId);
    }

    /**
     * 학교가 주어진 범위 밖이면 NOT_FOUND.
     * Fails with {@code NOT_FOUND} unless the school is inside the given scope.
     *
     * @param scope    scope to check
     * @param schoolId school ID
     */
    // req: NFR-SEC-ACCESS
    public void requireSchoolInScope(AccessScope scope, long schoolId) {
        if (scope.all()) {
            return;
        }
        long[] location = jdbc.sql("""
                        select s.district_id, d.province_id
                        from schools s join districts d on d.id = s.district_id
                        where s.id = ?""")
                .param(schoolId)
                .query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)})
                .optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (!scope.covers(schoolId, location[0], location[1])) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
    }
}
