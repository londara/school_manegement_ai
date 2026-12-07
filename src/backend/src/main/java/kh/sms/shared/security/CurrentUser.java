package kh.sms.shared.security;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 로그인한 사용자 (액세스 토큰 + 역할 카탈로그에서 만든다).
 * The logged-in user, built from the access token and the role catalog.
 *
 * @param userId             user ID
 * @param username           username
 * @param roles              roles with scopes
 * @param permissions        permission codes of all roles
 * @param mustChangePassword first login: only password change is allowed (BR-054)
 * @param sessionFamily      session family of the current device (for logout / password change)
 */
// req: FR-AUTH-004/008, API §4
public record CurrentUser(
        long userId,
        String username,
        List<RoleGrant> roles,
        Set<String> permissions,
        boolean mustChangePassword,
        UUID sessionFamily) {

    /**
     * 복사 생성자: 불변 컬렉션.
     * Makes the collections immutable.
     */
    public CurrentUser {
        roles = List.copyOf(roles);
        permissions = Set.copyOf(permissions);
    }

    /**
     * 권한 보유 여부.
     * Tells whether the user has a permission.
     *
     * @param permission permission code
     * @return {@code true} when one of the roles has it
     */
    public boolean has(String permission) {
        return permissions.contains(permission);
    }

    /**
     * 특정 역할 보유 여부.
     * Tells whether the user has a role.
     *
     * @param roleCode role code
     * @return {@code true} when the user has the role
     */
    public boolean hasRole(String roleCode) {
        return roles.stream().anyMatch(r -> r.roleCode().equals(roleCode));
    }
}
