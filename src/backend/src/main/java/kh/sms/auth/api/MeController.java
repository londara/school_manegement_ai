package kh.sms.auth.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kh.sms.auth.application.AccountService;
import kh.sms.auth.application.SessionService;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import kh.sms.shared.security.RoleCatalogService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 내 정보·내 기기 API.
 * "Me" endpoints: profile and devices (API-AUTH-08..11).
 */
// req: FR-AUTH-005, FR-AUTH-008, FR-AUTH-009
@Tag(name = "02 My account", description = "Current user, language, own sessions (API-AUTH-08)")
@RestController
@RequestMapping("/api/v1/me")
public class MeController {

    /**
     * 내 정보 수정 요청 (보낸 값만 바뀐다).
     * Profile update; only the fields sent are changed.
     *
     * @param displayName       name
     * @param phone             phone (digits, spaces, +)
     * @param email             email
     * @param preferredLanguage km or en
     */
    public record UpdateMeRequest(
            @Size(min = 1, max = 200) String displayName,
            @Pattern(regexp = "^$|^[+0-9 ]{6,20}$") String phone,   // "" clears the phone
            @Email @Size(max = 150) String email,
            @Pattern(regexp = "^(km|en)$") String preferredLanguage) {
    }

    /**
     * 기기 세션 하나.
     * One device session.
     *
     * @param id         session ID
     * @param deviceName device
     * @param ipAddress  IP address
     * @param createdAt  first login on this device
     * @param lastUsedAt last activity
     * @param current    this device
     */
    public record SessionItem(String id, String deviceName, String ipAddress, Instant createdAt, Instant lastUsedAt,
            boolean current) {
    }

    private final AccountService accounts;
    private final SessionService sessions;
    private final RoleCatalogService catalog;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param accounts accounts
     * @param sessions sessions
     * @param catalog  role catalog
     */
    public MeController(AccountService accounts, SessionService sessions, RoleCatalogService catalog) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.catalog = catalog;
    }

    /**
     * 내 정보.
     * The current user's profile, roles and permissions.
     *
     * @return the profile
     */
    // req: FR-AUTH-008, API-AUTH-08
    @GetMapping
    public ResponseEntity<MeResponse> me() {
        return AuthController.noStore(MeResponse.of(accounts.get(CurrentUsers.require().userId()), catalog.load()));
    }

    /**
     * 내 정보 수정.
     * Updates the profile.
     *
     * @param body fields to change
     * @return the profile
     */
    // req: FR-AUTH-009, API-AUTH-09
    @PatchMapping
    public ResponseEntity<MeResponse> update(@Valid @RequestBody UpdateMeRequest body) {
        long userId = CurrentUsers.require().userId();
        return AuthController.noStore(MeResponse.of(accounts.updateProfile(userId, body.displayName(), body.phone(),
                body.email(), body.preferredLanguage()), catalog.load()));
    }

    /**
     * 내 기기 목록.
     * The user's active devices.
     *
     * @return devices
     */
    // req: FR-AUTH-005, API-AUTH-10
    @GetMapping("/sessions")
    public List<SessionItem> sessions() {
        CurrentUser me = CurrentUsers.require();
        UUID current = me.sessionFamily();
        return sessions.active(me.userId()).stream()
                .map(s -> new SessionItem(Long.toString(s.id()), s.deviceName(), s.ipAddress(), s.createdAt(),
                        s.lastUsedAt(), s.familyId().equals(current)))
                .toList();
    }

    /**
     * 내 기기 하나 로그아웃.
     * Logs out one of the user's devices.
     *
     * @param sessionId session ID
     * @return 204
     */
    // req: FR-AUTH-005, API-AUTH-11
    @DeleteMapping("/sessions/{sessionId}")
    public ResponseEntity<Void> endSession(@PathVariable long sessionId) {
        sessions.endSession(CurrentUsers.require().userId(), sessionId);
        return ResponseEntity.noContent().build();
    }
}
