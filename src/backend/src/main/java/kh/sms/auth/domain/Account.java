package kh.sms.auth.domain;

import java.util.List;
import kh.sms.shared.security.RoleGrant;

/**
 * 로그인 계정 정보 (토큰 발급·응답용).
 * A user account as needed for tokens and the "me" response.
 *
 * @param id                 user ID
 * @param username           username
 * @param displayName        display name
 * @param phone              phone number (may be {@code null})
 * @param email              email (may be {@code null})
 * @param preferredLanguage  {@code km} or {@code en}
 * @param mustChangePassword first-login flag
 * @param active             account enabled
 * @param permissionVersion  bumped on role / permission / logout-all changes
 * @param roles              roles with scopes
 */
// req: FR-AUTH-001..009
public record Account(
        long id,
        String username,
        String displayName,
        String phone,
        String email,
        String preferredLanguage,
        boolean mustChangePassword,
        boolean active,
        int permissionVersion,
        List<RoleGrant> roles) {

    /**
     * 불변 복사.
     * Makes the role list immutable.
     */
    public Account {
        roles = List.copyOf(roles);
    }
}
