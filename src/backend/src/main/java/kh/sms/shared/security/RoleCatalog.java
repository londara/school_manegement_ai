package kh.sms.shared.security;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 역할 목록과 역할별 권한 (DB에서 읽어 캐시).
 * All roles with their permissions, read from the database and cached.
 *
 * @param roles roles by code
 */
// req: FR-ADM-003, API §4.1, BR-052
public record RoleCatalog(Map<String, RoleInfo> roles) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 역할 하나.
     * One role.
     *
     * @param id          role ID
     * @param code        role code
     * @param nameKh      Khmer name
     * @param nameEn      English name
     * @param scopeType   required scope type
     * @param rank        role rank (a user may only give roles with rank ≤ their own)
     * @param permissions permission codes
     */
    public record RoleInfo(int id, String code, String nameKh, String nameEn, String scopeType, int rank,
            List<String> permissions) implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;
    }

    /**
     * 역할들의 권한을 합친다.
     * Collects the permissions of the given roles.
     *
     * @param grants role grants
     * @return permission codes
     */
    // req: API §4 layer 1
    public Set<String> permissionsOf(List<RoleGrant> grants) {
        Set<String> out = new TreeSet<>();
        for (RoleGrant g : grants) {
            RoleInfo info = roles.get(g.roleCode());
            if (info != null) {
                out.addAll(info.permissions());
            }
        }
        return out;
    }

    /**
     * 역할 코드로 찾기.
     * Finds a role by code.
     *
     * @param code role code
     * @return the role or {@code null}
     */
    public RoleInfo get(String code) {
        return roles.get(code);
    }
}
