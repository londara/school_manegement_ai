package kh.sms.auth.api;

import java.util.List;
import java.util.Set;
import kh.sms.auth.domain.Account;
import kh.sms.shared.security.RoleCatalog;

/**
 * 내 정보 응답 (역할, 권한, 언어, 첫 로그인 여부).
 * The "me" response: profile, roles with scopes, permissions, language, first-login flag (API-AUTH-08).
 *
 * @param id                 user ID (string, API §2)
 * @param username           username
 * @param displayName        display name
 * @param phone              phone
 * @param email              email
 * @param preferredLanguage  km / en
 * @param mustChangePassword first login
 * @param roles              roles with scope
 * @param permissions        permission codes (the frontend builds the role-based menu from these)
 */
// req: FR-AUTH-008, FR-AUTH-009, API-AUTH-08
public record MeResponse(
        String id,
        String username,
        String displayName,
        String phone,
        String email,
        String preferredLanguage,
        boolean mustChangePassword,
        List<Role> roles,
        Set<String> permissions) {

    /**
     * 역할 하나.
     * One role.
     *
     * @param code      role code
     * @param nameKh    Khmer name
     * @param nameEn    English name
     * @param scopeType scope type
     * @param scopeId   school / district / province ID (string) or {@code null}
     */
    public record Role(String code, String nameKh, String nameEn, String scopeType, String scopeId) {
    }

    /**
     * 계정으로 응답을 만든다.
     * Builds the response from an account.
     *
     * @param a       account
     * @param catalog role catalog
     * @return the response
     */
    public static MeResponse of(Account a, RoleCatalog catalog) {
        List<Role> roles = a.roles().stream().map(g -> {
            RoleCatalog.RoleInfo info = catalog.get(g.roleCode());
            return new Role(g.roleCode(), info == null ? g.roleCode() : info.nameKh(),
                    info == null ? g.roleCode() : info.nameEn(), g.scopeType(),
                    g.scopeId() == null ? null : g.scopeId().toString());
        }).toList();
        return new MeResponse(Long.toString(a.id()), a.username(), a.displayName(), a.phone(), a.email(),
                a.preferredLanguage(), a.mustChangePassword(), roles, catalog.permissionsOf(a.roles()));
    }
}
