package kh.sms.auth.application;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.auth.domain.Account;
import kh.sms.auth.infrastructure.AccountRepository;
import kh.sms.auth.security.PermissionVersions;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.security.SecurityProperties;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 내 계정: 조회, 정보 수정, 비밀번호 변경.
 * The user's own account: read, edit profile, change password.
 */
// req: FR-AUTH-003, FR-AUTH-009, BR-054, API-AUTH-05/08/09
@Service
public class AccountService {

    private final AccountRepository accounts;
    private final PasswordEncoder passwords;
    private final PermissionVersions versions;
    private final SessionService sessions;
    private final AuditService audit;
    private final SecurityProperties props;
    private final TransactionTemplate tx;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param accounts  accounts
     * @param passwords password encoder
     * @param versions  permission versions
     * @param sessions  sessions
     * @param audit     audit log
     * @param props     security settings
     * @param tx        short transactions (password hashing stays outside them)
     */
    public AccountService(AccountRepository accounts, PasswordEncoder passwords, PermissionVersions versions,
            SessionService sessions, AuditService audit, SecurityProperties props, TransactionTemplate tx) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.versions = versions;
        this.sessions = sessions;
        this.audit = audit;
        this.props = props;
        this.tx = tx;
    }

    /**
     * 계정 조회.
     * Loads an account.
     *
     * @param userId user ID
     * @return the account
     */
    // req: API-AUTH-08
    @Transactional(readOnly = true)
    public Account get(long userId) {
        return accounts.findAccount(userId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    /**
     * 내 정보 수정 (이름, 전화, 이메일, 언어).
     * Updates the user's own profile.
     *
     * @param userId            user ID
     * @param displayName       new name or {@code null} to keep
     * @param phone             new phone or {@code null} to keep
     * @param email             new email or {@code null} to keep
     * @param preferredLanguage {@code km} / {@code en} or {@code null} to keep
     * @return the updated account
     */
    // req: FR-AUTH-009, API-AUTH-09
    @Transactional
    public Account updateProfile(long userId, String displayName, String phone, String email,
            String preferredLanguage) {
        Account a = get(userId);
        accounts.updateProfile(userId, displayName != null ? displayName : a.displayName(),
                // blank ("") clears an optional field; null keeps it
                phone != null ? (phone.isBlank() ? null : phone) : a.phone(),
                email != null ? (email.isBlank() ? null : email) : a.email(),
                preferredLanguage != null ? preferredLanguage : a.preferredLanguage());
        return get(userId);
    }

    /**
     * 비밀번호 변경: 다른 기기 로그아웃, 이 기기는 새 토큰.
     * Changes the password; other devices are logged out, this device gets a new access token.
     *
     * @param userId          user ID
     * @param currentPassword current password
     * @param newPassword     new password
     * @param currentFamily   session family of this device
     * @return the updated account
     */
    // req: FR-AUTH-003, BR-054, API-AUTH-05, Appendix A.3
    public Account changePassword(long userId, String currentPassword, String newPassword, UUID currentFamily) {
        // Both hashes (check + new) run outside any transaction: no database connection is held while they wait
        // for a hash slot (BoundedPasswordEncoder) — every teacher changes the temporary password on day one.
        String hash = tx.execute(status -> accounts.passwordHash(userId).orElse(null));
        if (hash == null) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED);
        }
        if (!passwords.matches(currentPassword, hash)) {
            throw new ApiException(ErrorCode.WRONG_CURRENT_PASSWORD);
        }
        int min = props.password().minLength();
        if (newPassword.length() < min) {
            throw new ApiException(ErrorCode.WEAK_PASSWORD, Map.of("min", min));
        }
        if (newPassword.equals(currentPassword)) {
            throw new ApiException(ErrorCode.PASSWORD_SAME_AS_OLD);
        }
        String newHash = passwords.encode(newPassword);
        return tx.execute(status -> {
            accounts.updatePassword(userId, newHash, false);
            sessions.endOtherSessions(userId, currentFamily);
            versions.bump(Set.of(userId));
            audit.record(AuditEntry.of("CHANGE_PASSWORD", "users", userId, null, null,
                    Map.of("passwordChanged", true)));
            return get(userId);
        });
    }
}
