package kh.sms.auth.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import kh.sms.auth.application.UserAdminService;
import kh.sms.auth.application.UserAdminService.RoleSpec;
import kh.sms.auth.application.UserAdminService.UserDetail;
import kh.sms.auth.application.UserAdminService.UserRow;
import kh.sms.auth.application.UserAdminService.WithPassword;
import kh.sms.shared.web.PageResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 사용자·역할 관리 API (USER_MANAGE).
 * User and role administration endpoints (permission {@code USER_MANAGE}) — API §9.5.
 */
// req: FR-ADM-002, FR-AUTH-007, API-USR-01..09
@Tag(name = "03 Users", description = "Users, roles with scope, reset password, unlock (API-USR)")
@RestController
@RequestMapping("/api/v1/users")
public class UserAdminController {

    /**
     * 역할 지정 요청.
     * Role assignment request.
     *
     * @param roleCode   role code
     * @param schoolId   school (string ID)
     * @param districtId district (string ID)
     * @param provinceId province (string ID)
     */
    public record RoleRequest(@NotBlank String roleCode,
            @Pattern(regexp = "^[0-9]{1,18}$") String schoolId,
            @Pattern(regexp = "^[0-9]{1,9}$") String districtId,
            @Pattern(regexp = "^[0-9]{1,4}$") String provinceId) {

        RoleSpec spec() {
            return new RoleSpec(roleCode, parse(schoolId), parse(districtId), parse(provinceId));
        }

        private static Long parse(String id) {
            return id == null ? null : Long.valueOf(id);
        }
    }

    /**
     * 사용자 생성 요청.
     * User creation request.
     *
     * @param username          username (letters, digits, dot, dash, underscore)
     * @param displayName       name
     * @param phone             phone
     * @param email             email
     * @param preferredLanguage km or en
     * @param role              first role (required for school-level admins)
     */
    public record CreateUserRequest(
            @NotBlank @Size(min = 3, max = 100) @Pattern(regexp = "^[A-Za-z0-9._-]+$") String username,
            @NotBlank @Size(max = 200) String displayName,
            @Pattern(regexp = "^[+0-9 ]{6,20}$") String phone,
            @Email @Size(max = 150) String email,
            @Pattern(regexp = "^(km|en)$") String preferredLanguage,
            @Valid RoleRequest role) {
    }

    /**
     * 사용자 수정 요청 (버전 필수).
     * User update request; {@code version} is required (optimistic locking).
     *
     * @param version     version the client saw
     * @param displayName name
     * @param phone       phone
     * @param email       email
     * @param isActive    active flag
     */
    public record UpdateUserRequest(
            @NotNull Integer version,
            @Size(min = 1, max = 200) String displayName,
            @Pattern(regexp = "^$|^[+0-9 ]{6,20}$") String phone,   // "" clears the phone
            @Email @Size(max = 150) String email,
            Boolean isActive) {
    }

    private final UserAdminService users;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param users user administration
     */
    public UserAdminController(UserAdminService users) {
        this.users = users;
    }

    /**
     * 범위 안 사용자 목록.
     * Lists users in scope.
     *
     * @param schoolId school filter
     * @param roleCode role filter
     * @param q        search text
     * @param isActive active filter
     * @param cursor   cursor
     * @param limit    page size
     * @return the page
     */
    // req: API-USR-01
    @GetMapping
    public PageResponse<UserRow> list(@RequestParam(required = false) Long schoolId,
            @RequestParam(required = false) String roleCode, @RequestParam(required = false) String q,
            @RequestParam(required = false) Boolean isActive, @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit) {
        return users.list(new UserAdminService.Filter(schoolId, roleCode, q, isActive), cursor, limit);
    }

    /**
     * 사용자 상세.
     * User details.
     *
     * @param userId user ID
     * @return the details
     */
    // req: API-USR-02
    @GetMapping("/{userId}")
    public UserDetail get(@PathVariable long userId) {
        return users.get(userId);
    }

    /**
     * 사용자 생성: 임시 비밀번호는 응답에 한 번만.
     * Creates a user; the temporary password appears only in this response.
     *
     * @param body request
     * @return 201 with the user and the temporary password
     */
    // req: API-USR-03, BR-054
    @PostMapping
    public ResponseEntity<WithPassword> create(@Valid @RequestBody CreateUserRequest body) {
        WithPassword created = users.create(body.username(), body.displayName(), body.phone(), body.email(),
                body.preferredLanguage(), body.role() == null ? null : body.role().spec());
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(created);
    }

    /**
     * 사용자 수정.
     * Updates a user.
     *
     * @param userId user ID
     * @param body   request
     * @return the user
     */
    // req: API-USR-04
    @PatchMapping("/{userId}")
    public UserDetail update(@PathVariable long userId, @Valid @RequestBody UpdateUserRequest body) {
        return users.update(userId, body.version(), body.displayName(), body.phone(), body.email(), body.isActive());
    }

    /**
     * 역할 지정.
     * Gives a role.
     *
     * @param userId user ID
     * @param body   role
     * @return the user
     */
    // req: API-USR-05
    @PostMapping("/{userId}/roles")
    public UserDetail assignRole(@PathVariable long userId, @Valid @RequestBody RoleRequest body) {
        return users.assignRole(userId, body.spec());
    }

    /**
     * 역할 제거.
     * Removes a role.
     *
     * @param userId     user ID
     * @param userRoleId assignment ID
     * @return 204
     */
    // req: API-USR-06
    @DeleteMapping("/{userId}/roles/{userRoleId}")
    public ResponseEntity<Void> removeRole(@PathVariable long userId, @PathVariable long userRoleId) {
        users.removeRole(userId, userRoleId);
        return ResponseEntity.noContent().build();
    }

    /**
     * 비밀번호 초기화.
     * Resets the password.
     *
     * @param userId user ID
     * @return the user and the temporary password
     */
    // req: API-USR-07
    @PostMapping("/{userId}/reset-password")
    public ResponseEntity<WithPassword> resetPassword(@PathVariable long userId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(users.resetPassword(userId));
    }

    /**
     * 잠금 해제.
     * Unlocks an account.
     *
     * @param userId user ID
     * @return the user
     */
    // req: API-USR-08
    @PostMapping("/{userId}/unlock")
    public UserDetail unlock(@PathVariable long userId) {
        return users.unlock(userId);
    }

    /**
     * 강제 로그아웃.
     * Forces logout on all devices.
     *
     * @param userId user ID
     * @return 204
     */
    // req: API-USR-09
    @PostMapping("/{userId}/logout-all")
    public ResponseEntity<Void> logoutAll(@PathVariable long userId) {
        users.logoutEverywhere(userId);
        return ResponseEntity.noContent().build();
    }
}
