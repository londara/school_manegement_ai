package kh.sms.auth.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.auth.infrastructure.AccountRepository;
import kh.sms.auth.security.PermissionVersions;
import kh.sms.shared.db.Like;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.i18n.MessageKey;
import kh.sms.shared.logging.PiiMask;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.AccessScope;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.RoleCatalog;
import kh.sms.shared.security.RoleCatalogService;
import kh.sms.shared.web.Cursor;
import kh.sms.shared.web.PageResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자·역할 관리 (학교 관리자·교장은 자기 학교 안에서만).
 * User and role administration; school directors / admins only inside their own school (API-USR-01..09).
 *
 * <p>Rules: the role's scope must match the role (ROLE_SCOPE_MISMATCH, BR-050); nobody gives a role ranked
 * above their own (ROLE_NOT_ALLOWED, BR-052); users and schools outside the caller's scope are NOT_FOUND.
 * Every change is audited and bumps the target user's permission version so old tokens stop working.
 */
// req: FR-ADM-002, FR-AUTH-003, FR-AUTH-007, BR-050, BR-052, BR-054, UC-002
@Service
public class UserAdminService {

    /** Permission needed for all user administration. */
    static final String USER_MANAGE = "USER_MANAGE";

    /**
     * 목록 필터.
     * List filter.
     *
     * @param schoolId users with a role in this school
     * @param roleCode users with this role
     * @param q        part of username or name
     * @param active   active flag
     */
    public record Filter(Long schoolId, String roleCode, String q, Boolean active) {
    }

    /**
     * 목록 행 (전화번호 가림).
     * List row; the phone number is masked (SEC-07).
     *
     * @param id          user ID
     * @param username    username
     * @param displayName name
     * @param phoneMasked masked phone
     * @param active      active
     * @param locked      currently locked
     */
    public record UserRow(String id, String username, String displayName, String phoneMasked, boolean active,
            boolean locked) {
    }

    /**
     * 사용자 상세.
     * User details.
     *
     * @param id                 user ID
     * @param username           username
     * @param displayName        name
     * @param phone              phone
     * @param email              email
     * @param preferredLanguage  language
     * @param active             active
     * @param locked             currently locked
     * @param mustChangePassword first login pending
     * @param lastLoginAt        last login
     * @param version            version for optimistic locking
     * @param roles              roles
     */
    public record UserDetail(String id, String username, String displayName, String phone, String email,
            String preferredLanguage, boolean active, boolean locked, boolean mustChangePassword, Instant lastLoginAt,
            int version, List<UserRole> roles) {
    }

    /**
     * 사용자 역할 (삭제용 ID 포함).
     * A user's role assignment.
     *
     * @param userRoleId assignment ID (for removal)
     * @param roleCode   role code
     * @param scopeType  scope type
     * @param scopeId    scope ID
     */
    public record UserRole(String userRoleId, String roleCode, String scopeType, String scopeId) {
    }

    /**
     * 역할 지정 요청.
     * Role assignment.
     *
     * @param roleCode   role code
     * @param schoolId   school (SCHOOL roles)
     * @param districtId district (DISTRICT roles)
     * @param provinceId province (PROVINCE roles)
     */
    public record RoleSpec(String roleCode, Long schoolId, Long districtId, Long provinceId) {
    }

    /**
     * 생성 결과: 임시 비밀번호는 이 응답에서만 한 번 보인다.
     * Creation / reset result; the temporary password is shown only in this response.
     *
     * @param user              the user
     * @param temporaryPassword temporary password
     */
    public record WithPassword(UserDetail user, String temporaryPassword) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final RoleCatalogService catalog;
    private final AccountRepository accounts;
    private final PasswordEncoder passwords;
    private final PermissionVersions versions;
    private final SessionService sessions;
    private final AuditService audit;
    private final TemporaryPasswordExpiry expiry;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc      JDBC client
     * @param guard     access guard
     * @param catalog   role catalog
     * @param accounts  accounts
     * @param passwords password encoder
     * @param versions  permission versions
     * @param sessions  sessions
     * @param audit     audit log
     * @param expiry    when temporary passwords stop working (RA-5-06)
     */
    public UserAdminService(JdbcClient jdbc, AccessGuard guard, RoleCatalogService catalog,
            AccountRepository accounts, PasswordEncoder passwords, PermissionVersions versions,
            SessionService sessions, AuditService audit, TemporaryPasswordExpiry expiry) {
        this.expiry = expiry;
        this.jdbc = jdbc;
        this.guard = guard;
        this.catalog = catalog;
        this.accounts = accounts;
        this.passwords = passwords;
        this.versions = versions;
        this.sessions = sessions;
        this.audit = audit;
    }

    /**
     * 범위 안 사용자 목록 (키셋 페이지).
     * Users inside the caller's scope, keyset-paged.
     *
     * @param filter filter
     * @param cursor cursor
     * @param limit  page size
     * @return the page
     */
    // req: API-USR-01, API §5
    @Transactional(readOnly = true)
    public PageResponse<UserRow> list(Filter filter, String cursor, Integer limit) {
        AccessScope scope = guard.scopeFor(USER_MANAGE);
        int size = Cursor.limit(limit);
        StringBuilder sql = new StringBuilder("""
                select u.id, u.username, u.display_name, u.phone, u.is_active, u.locked_until
                from users u where u.id > ?""");
        List<Object> params = new ArrayList<>();
        params.add(Cursor.decode(cursor));
        if (!scope.all()) {
            sql.append(" and exists (select 1 from user_roles ur join schools s on s.id = ur.school_id")
                    .append(" join districts d on d.id = s.district_id where ur.user_id = u.id and (")
                    .append(inClause("ur.school_id", scope.schoolIds(), params)).append(" or ")
                    .append(inClause("s.district_id", scope.districtIds(), params)).append(" or ")
                    .append(inClause("d.province_id", scope.provinceIds(), params)).append("))");
        }
        if (filter.schoolId() != null) {
            guard.requireSchoolInScope(scope, filter.schoolId());
            sql.append(" and exists (select 1 from user_roles ur2 where ur2.user_id = u.id and ur2.school_id = ?)");
            params.add(filter.schoolId());
        }
        if (filter.roleCode() != null) {
            sql.append(" and exists (select 1 from user_roles ur3 join roles r on r.id = ur3.role_id")
                    .append(" where ur3.user_id = u.id and r.code = ?)");
            params.add(filter.roleCode());
        }
        if (filter.q() != null && filter.q().length() >= 2) {
            sql.append(" and (lower(u.username) like ? or lower(u.display_name) like ?)");
            String like = Like.containsLower(filter.q());
            params.add(like);
            params.add(like);
        }
        if (filter.active() != null) {
            sql.append(" and u.is_active = ?");
            params.add(filter.active());
        }
        sql.append(" order by u.id limit ?");
        params.add(size + 1);
        Instant now = Instant.now();
        List<UserRow> rows = jdbc.sql(sql.toString()).params(params)
                .query((rs, n) -> new UserRow(Long.toString(rs.getLong("id")), rs.getString("username"),
                        rs.getString("display_name"), PiiMask.maskPhone(rs.getString("phone")),
                        rs.getBoolean("is_active"), isLocked(rs.getTimestamp("locked_until"), now)))
                .list();
        return Cursor.page(rows, size, r -> Long.parseLong(r.id()));
    }

    /**
     * 사용자 상세 (범위 밖이면 NOT_FOUND).
     * User details; NOT_FOUND outside the caller's scope.
     *
     * @param userId user ID
     * @return the details
     */
    // req: API-USR-02
    @Transactional(readOnly = true)
    public UserDetail get(long userId) {
        requireVisible(guard.scopeFor(USER_MANAGE), userId);
        return detail(userId);
    }

    /**
     * 사용자 생성 (임시 비밀번호, 첫 로그인 시 변경). 전국 관리자가 아니면 첫 역할 필수.
     * Creates a user with a temporary password. Callers without nationwide scope must give the first role,
     * so the new user is inside their scope from the start.
     *
     * @param username          username
     * @param displayName       name
     * @param phone             phone
     * @param email             email
     * @param preferredLanguage language (default km)
     * @param role              first role (required unless nationwide caller)
     * @return the user and the temporary password
     */
    // req: FR-ADM-002, FR-AUTH-003, BR-054, API-USR-03
    @Transactional
    public WithPassword create(String username, String displayName, String phone, String email,
            String preferredLanguage, RoleSpec role) {
        AccessScope scope = guard.scopeFor(USER_MANAGE);
        CurrentUser caller = kh.sms.shared.security.CurrentUsers.require();
        if (role == null && !scope.all()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                    List.of(FieldViolation.of("role", FieldErrorCode.REQUIRED)), Map.of());
        }
        if (role != null) {
            checkGrant(scope, caller, role);
        }
        if (accounts.usernameTaken(username)) {
            throw new ApiException(ErrorCode.USERNAME_TAKEN);
        }
        String temporary = TemporaryPasswords.generate();
        long id = accounts.insert(username, passwords.encode(temporary), displayName, phone, email,
                preferredLanguage == null ? "km" : preferredLanguage, expiry.fromNow());
        Map<String, Object> created = new LinkedHashMap<>();
        created.put("username", username);
        created.put("displayName", displayName);
        audit.record(AuditEntry.of("INSERT", "users", id, role == null ? null : role.schoolId(), null, created));
        if (role != null) {
            insertRole(id, role, caller);
        }
        return new WithPassword(detail(id), temporary);
    }

    /**
     * 사용자 정보 수정 (버전 확인). 비활성화 시 모든 세션 종료.
     * Updates a user (optimistic locking); disabling ends all sessions.
     *
     * @param userId      user ID
     * @param version     version the client saw
     * @param displayName new name or {@code null}
     * @param phone       new phone or {@code null}
     * @param email       new email or {@code null}
     * @param active      new active flag or {@code null}
     * @return the updated user
     */
    // req: API-USR-04, API §8
    @Transactional
    public UserDetail update(long userId, int version, String displayName, String phone, String email,
            Boolean active) {
        AccessScope scope = guard.scopeFor(USER_MANAGE);
        CurrentUser caller = kh.sms.shared.security.CurrentUsers.require();
        requireVisible(scope, userId);
        requireNotOutranked(caller, userId);
        requireAccountControl(caller, scope, userId);
        UserDetail before = detail(userId);
        if (before.version() != version) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        if (Boolean.FALSE.equals(active) && userId == caller.userId()) {
            throw new ApiException(ErrorCode.CANNOT_DISABLE_SELF);
        }
        Map<String, Object> oldData = new LinkedHashMap<>();
        Map<String, Object> newData = new LinkedHashMap<>();
        String name = change("displayName", before.displayName(), displayName, oldData, newData);
        String newPhone = clearable("phone", before.phone(), phone, oldData, newData);
        String newEmail = clearable("email", before.email(), email, oldData, newData);
        Boolean newActive = change("active", before.active(), active, oldData, newData);
        int updated = jdbc.sql("""
                        update users set display_name = ?, phone = ?, email = ?, is_active = ?, version = version + 1,
                               updated_at = current_timestamp where id = ? and version = ?""")
                .param(name).param(newPhone).param(newEmail).param(newActive).param(userId).param(version).update();
        if (updated == 0) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        if (before.active() && !newActive) {
            sessions.logoutEverywhere(userId, "ACCOUNT_DISABLED");
        }
        if (!newData.isEmpty()) {
            audit.record(AuditEntry.of("UPDATE", "users", userId, null, oldData, newData));
        }
        return detail(userId);
    }

    /**
     * 역할 지정.
     * Gives a role to a user.
     *
     * @param userId user ID
     * @param role   role and scope
     * @return the updated user
     */
    // req: FR-ADM-002, BR-050, BR-052, API-USR-05
    @Transactional
    public UserDetail assignRole(long userId, RoleSpec role) {
        AccessScope scope = guard.scopeFor(USER_MANAGE);
        CurrentUser caller = kh.sms.shared.security.CurrentUsers.require();
        requireVisible(scope, userId);
        if (userId == caller.userId()) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        requireNotOutranked(caller, userId);
        checkGrant(scope, caller, role);
        insertRole(userId, role, caller);
        return detail(userId);
    }

    /**
     * 역할 제거.
     * Removes a role from a user.
     *
     * @param userId     user ID
     * @param userRoleId assignment ID
     */
    // req: API-USR-06
    @Transactional
    public void removeRole(long userId, long userRoleId) {
        AccessScope scope = guard.scopeFor(USER_MANAGE);
        CurrentUser caller = kh.sms.shared.security.CurrentUsers.require();
        requireVisible(scope, userId);
        if (userId == caller.userId()) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        requireNotOutranked(caller, userId);
        RoleSpec existing = jdbc.sql("""
                        select r.code, ur.school_id, cast(ur.district_id as bigint), cast(ur.province_id as bigint)
                        from user_roles ur join roles r on r.id = ur.role_id where ur.id = ? and ur.user_id = ?""")
                .param(userRoleId).param(userId)
                .query((rs, n) -> new RoleSpec(rs.getString(1), (Long) rs.getObject(2, Long.class),
                        (Long) rs.getObject(3, Long.class), (Long) rs.getObject(4, Long.class)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        checkGrant(scope, caller, existing);
        jdbc.sql("delete from user_roles where id = ?").param(userRoleId).update();
        versions.bump(Set.of(userId));
        audit.record(AuditEntry.of("DELETE", "user_roles", userRoleId, existing.schoolId(),
                roleData(existing), null));
    }

    /**
     * 비밀번호 초기화: 새 임시 비밀번호, 모든 세션 종료.
     * Resets the password: new temporary password, all sessions ended.
     *
     * @param userId user ID
     * @return the user and the temporary password
     */
    // req: FR-AUTH-007, BR-058, API-USR-07
    @Transactional
    public WithPassword resetPassword(long userId) {
        AccessScope scope = guard.scopeFor(USER_MANAGE);
        CurrentUser caller = kh.sms.shared.security.CurrentUsers.require();
        if (userId == caller.userId()) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        requireVisible(scope, userId);
        requireNotOutranked(caller, userId);
        requireAccountControl(caller, scope, userId);
        String temporary = TemporaryPasswords.generate();
        accounts.setTemporaryPassword(userId, passwords.encode(temporary), expiry.fromNow());
        sessions.logoutEverywhere(userId, "PASSWORD_RESET");
        audit.record(AuditEntry.of("RESET_PASSWORD", "users", userId, null, null, Map.of("mustChangePassword", true)));
        return new WithPassword(detail(userId), temporary);
    }

    /**
     * 잠금 해제.
     * Unlocks an account.
     *
     * @param userId user ID
     * @return the user
     */
    // req: FR-AUTH-007, API-USR-08
    @Transactional
    public UserDetail unlock(long userId) {
        AccessScope scope = guard.scopeFor(USER_MANAGE);
        CurrentUser caller = kh.sms.shared.security.CurrentUsers.require();
        requireVisible(scope, userId);
        requireNotOutranked(caller, userId);
        requireAccountControl(caller, scope, userId);
        accounts.unlock(userId);
        audit.record(AuditEntry.of("UNLOCK", "users", userId, null, null, Map.of("locked", false)));
        return detail(userId);
    }

    /**
     * 모든 기기에서 강제 로그아웃.
     * Forces logout on every device (e.g. lost phone).
     *
     * @param userId user ID
     */
    // req: FR-AUTH-007, API-USR-09
    @Transactional
    public void logoutEverywhere(long userId) {
        AccessScope scope = guard.scopeFor(USER_MANAGE);
        CurrentUser caller = kh.sms.shared.security.CurrentUsers.require();
        requireVisible(scope, userId);
        requireNotOutranked(caller, userId);
        requireAccountControl(caller, scope, userId);
        sessions.logoutEverywhere(userId, "ADMIN_LOGOUT");
        audit.record(AuditEntry.of("LOGOUT_ALL", "users", userId, null, null, Map.of("sessionsRevoked", true)));
    }

    // ------------------------------------------------------------------------------------------------

    private void checkGrant(AccessScope scope, CurrentUser caller, RoleSpec role) {
        RoleCatalog roles = catalog.load();
        RoleCatalog.RoleInfo info = role.roleCode() == null ? null : roles.get(role.roleCode());
        if (info == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                    List.of(FieldViolation.of("roleCode", FieldErrorCode.INVALID_VALUE)), Map.of());
        }
        if ("SCHOOL".equals(info.scopeType()) && role.schoolId() != null && !scope.all()) {
            guard.requireSchoolInScope(scope, role.schoolId());   // a school outside the scope stays unseen (404)
        }
        // N3-02: only the caller's roles that cover the school being granted count (a school admin of X who is
        // director of Y is still a school admin at X)
        int callerRank = "SCHOOL".equals(info.scopeType()) && role.schoolId() != null
                ? rankCovering(caller, List.of(schoolLocation(role.schoolId())))
                : highestRank(caller);
        if (info.rank() > callerRank) {
            throw new ApiException(ErrorCode.ROLE_NOT_ALLOWED);
        }
        String type = info.scopeType();
        boolean hasSchool = role.schoolId() != null;
        boolean hasDistrict = role.districtId() != null;
        boolean hasProvince = role.provinceId() != null;
        boolean matches = switch (type) {
            case "SCHOOL" -> hasSchool && !hasDistrict && !hasProvince;
            case "DISTRICT" -> hasDistrict && !hasSchool && !hasProvince;
            case "PROVINCE" -> hasProvince && !hasSchool && !hasDistrict;
            default -> !hasSchool && !hasDistrict && !hasProvince;
        };
        if (!matches) {
            if (Set.of("SCHOOL", "DISTRICT", "PROVINCE").contains(type)) {
                throw new ApiException(ErrorCode.ROLE_SCOPE_MISMATCH,
                        Map.of("role", info.code(), "scopeType", new MessageKey("scope." + type)));
            }
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                    List.of(FieldViolation.of("schoolId", FieldErrorCode.INVALID_VALUE)), Map.of());
        }
        if (!scope.all()) {
            // Callers without nationwide scope may only give school roles inside their scope.
            if (!"SCHOOL".equals(type)) {
                throw new ApiException(ErrorCode.ROLE_NOT_ALLOWED);
            }
            guard.requireSchoolInScope(scope, role.schoolId());
            return;
        }
        requireExists(type, role);
    }

    /** Where a role applies: a school, a district, a province, or everywhere (all null). */
    private record Location(Long schoolId, Long districtId, Long provinceId) {
    }

    /**
     * 호출자의 최고 등급 (모든 역할).
     * The caller's highest rank over all their roles. Used when the role being given has no school; the scope checks
     * that follow then decide (a caller without nationwide scope gives school roles only).
     *
     * @param caller the signed-in user
     * @return the rank, 0 without roles
     */
    // req: BR-052, re-review N3-07
    private int highestRank(CurrentUser caller) {
        RoleCatalog roles = catalog.load();
        return caller.roles().stream().map(g -> roles.get(g.roleCode())).filter(Objects::nonNull)
                .mapToInt(RoleCatalog.RoleInfo::rank).max().orElse(0);
    }

    /**
     * 대상 사용자에 대한 호출자의 등급 (대상의 모든 위치를 포함하는 역할만).
     * The caller's rank over a user: only the caller's roles that cover every place where the user works count
     * (re-review N3-02). One helper for every account check (re-review N3-07).
     *
     * @param caller the signed-in user
     * @param userId the user being managed
     * @return the rank, 0 when no role covers the user
     */
    // req: BR-052, re-review N3-02, N3-07
    private int callerRankOver(CurrentUser caller, long userId) {
        return rankCovering(caller, targetLocations(userId));
    }

    /**
     * 대상 사용자의 최고 등급 (모든 역할).
     * The user's highest rank over all their roles.
     *
     * @param userId user
     * @return the rank, 0 without roles
     */
    // req: BR-052, re-review N3-07
    private int targetRank(long userId) {
        RoleCatalog roles = catalog.load();
        return jdbc.sql("select r.code from user_roles ur join roles r on r.id = ur.role_id where ur.user_id = ?")
                .param(userId).query(String.class).list().stream().map(roles::get).filter(Objects::nonNull)
                .mapToInt(RoleCatalog.RoleInfo::rank).max().orElse(0);
    }

    /** The places where the user holds a staff or officer role (personal roles such as parent do not count). */
    private List<Location> targetLocations(long userId) {
        return jdbc.sql("""
                        select ur.school_id, coalesce(ur.district_id, s.district_id) as district_id,
                               coalesce(ur.province_id, d.province_id, sd.province_id) as province_id
                        from user_roles ur
                        left join schools s on s.id = ur.school_id
                        left join districts sd on sd.id = s.district_id
                        left join districts d on d.id = ur.district_id
                        where ur.user_id = ? and ur.scope_type <> 'SELF'""")
                .param(userId)
                .query((rs, n) -> new Location(rs.getObject("school_id", Long.class),
                        rs.getObject("district_id", Long.class), rs.getObject("province_id", Long.class)))
                .list();
    }

    private Location schoolLocation(long schoolId) {
        return jdbc.sql("""
                        select s.id, s.district_id, d.province_id from schools s
                        join districts d on d.id = s.district_id where s.id = ?""")
                .param(schoolId)
                .query((rs, n) -> new Location(rs.getLong("id"), rs.getLong("district_id"), rs.getLong("province_id")))
                .optional().orElse(new Location(schoolId, -1L, -1L));
    }

    /**
     * 대상 위치를 모두 포함하는 호출자 역할의 최고 등급 (재검토 N3-02).
     * The caller's highest rank among the roles whose scope covers every given place. A role at another school or
     * district does not count, so being director of school Y gives no power over school X. Personal roles never
     * count. A target with no staff role (empty list) is covered by every staff role.
     */
    // req: BR-052, re-review N3-02
    private int rankCovering(CurrentUser caller, List<Location> places) {
        RoleCatalog roles = catalog.load();
        return caller.roles().stream()
                .filter(g -> !"SELF".equals(g.scopeType()))
                .filter(g -> places.stream().allMatch(p -> covers(g, p)))
                .map(g -> roles.get(g.roleCode())).filter(Objects::nonNull)
                .mapToInt(RoleCatalog.RoleInfo::rank).max().orElse(0);
    }

    private static boolean covers(kh.sms.shared.security.RoleGrant grant, Location place) {
        if (grant.nationwide()) {
            return true;
        }
        Long id = grant.scopeId();
        return switch (grant.scopeType()) {
            case "PROVINCE" -> id != null && id.equals(place.provinceId());
            case "DISTRICT" -> id != null && id.equals(place.districtId());
            case "SCHOOL" -> id != null && id.equals(place.schoolId());
            default -> false;
        };
    }

    private void requireExists(String type, RoleSpec role) {
        String table;
        Long id;
        String field;
        switch (type) {
            case "SCHOOL" -> { table = "schools"; id = role.schoolId(); field = "schoolId"; }
            case "DISTRICT" -> { table = "districts"; id = role.districtId(); field = "districtId"; }
            case "PROVINCE" -> { table = "provinces"; id = role.provinceId(); field = "provinceId"; }
            default -> { return; }
        }
        int n = jdbc.sql("select count(*) from " + table + " where id = ?").param(id).query(Integer.class).single();
        if (n == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                    List.of(FieldViolation.of(field, FieldErrorCode.INVALID_VALUE)), Map.of());
        }
    }

    private void insertRole(long userId, RoleSpec role, CurrentUser caller) {
        RoleCatalog.RoleInfo info = catalog.load().get(role.roleCode());
        int dup = jdbc.sql("""
                        select count(*) from user_roles where user_id = ? and role_id = ?
                          and coalesce(school_id, 0) = ? and coalesce(district_id, 0) = ? and coalesce(province_id, 0) = ?""")
                .param(userId).param(info.id()).param(nz(role.schoolId())).param(nz(role.districtId()))
                .param(nz(role.provinceId())).query(Integer.class).single();
        if (dup > 0) {
            throw new ApiException(ErrorCode.ROLE_ALREADY_ASSIGNED);
        }
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        insert into user_roles (user_id, role_id, scope_type, school_id, district_id, province_id, created_by)
                        values (?, ?, ?, ?, ?, ?, ?)""")
                .param(userId).param(info.id()).param(info.scopeType()).param(role.schoolId())
                .param(role.districtId()).param(role.provinceId()).param(caller.userId())
                .update(keys, "id");
        versions.bump(Set.of(userId));
        audit.record(AuditEntry.of("INSERT", "user_roles", keys.getKeyAs(Long.class), role.schoolId(), null,
                roleData(role)));
    }

    /**
     * 상위 등급 사용자 보호 (BR-052).
     * Nobody manages a user who holds a role ranked above the caller's highest role: no password reset, update,
     * disable, unlock, forced logout or role change. Otherwise a school admin could reset the director's password
     * and log in with the temporary one (release review CR-01).
     *
     * @param caller the signed-in user
     * @param userId the user being managed
     */
    // req: BR-052, FR-ADM-002, FR-AUTH-007, release review CR-01
    private void requireNotOutranked(CurrentUser caller, long userId) {
        int callerRank = callerRankOver(caller, userId);
        int targetRank = targetRank(userId);
        if (targetRank > callerRank) {
            throw new ApiException(ErrorCode.ROLE_NOT_ALLOWED);
        }
    }

    /**
     * 계정 전체에 대한 조치 보호 (재검토 N-02).
     * Guards actions on the whole account (update or disable, password reset, unlock, log out everywhere) beyond
     * {@link #requireNotOutranked}: the target must rank below the caller (two school admins cannot take over each
     * other; the only exception is the super admin, who already controls the whole system, cross-validation
     * CX-R2-01), and unless the caller is nationwide every role of the target must be inside the caller's scope
     * (an admin of school X cannot reset a user who also works at school Y or in a district office). Personal
     * roles (parent, student) do not count. Role changes are checked per role elsewhere.
     *
     * @param caller the signed-in user
     * @param scope  the caller's user-management scope
     * @param userId the user being managed
     */
    // req: BR-052, FR-ADM-002, FR-AUTH-007, release re-review N-02, cross-validation CX-R2-01
    private void requireAccountControl(CurrentUser caller, AccessScope scope, long userId) {
        if (userId == caller.userId()) {
            return;
        }
        int callerRank = callerRankOver(caller, userId);
        int targetRank = targetRank(userId);
        boolean superAdmin = caller.roles().stream().anyMatch(g -> "SUPER_ADMIN".equals(g.roleCode()));
        if (!superAdmin && targetRank >= callerRank) {
            throw new ApiException(ErrorCode.ROLE_NOT_ALLOWED);
        }
        if (scope.all()) {
            return;
        }
        List<Object> params = new ArrayList<>();
        params.add(userId);
        String inSchool = "(" + inClause("ur.school_id", scope.schoolIds(), params) + " or "
                + inClause("s.district_id", scope.districtIds(), params) + " or "
                + inClause("sd.province_id", scope.provinceIds(), params) + ")";
        String inDistrict = "(" + inClause("ur.district_id", scope.districtIds(), params) + " or "
                + inClause("d.province_id", scope.provinceIds(), params) + ")";
        String inProvince = inClause("ur.province_id", scope.provinceIds(), params);
        String sql = "select count(*) from user_roles ur"
                + " left join schools s on s.id = ur.school_id"
                + " left join districts sd on sd.id = s.district_id"
                + " left join districts d on d.id = ur.district_id"
                + " where ur.user_id = ? and ur.scope_type <> 'SELF' and not ("
                + "(ur.school_id is not null and " + inSchool + ")"
                + " or (ur.school_id is null and ur.district_id is not null and " + inDistrict + ")"
                + " or (ur.school_id is null and ur.district_id is null and ur.province_id is not null and "
                + inProvince + "))";
        if (jdbc.sql(sql).params(params).query(Integer.class).single() > 0) {
            throw new ApiException(ErrorCode.ROLE_NOT_ALLOWED);
        }
    }

    private void requireVisible(AccessScope scope, long userId) {
        if (scope.all()) {
            int n = jdbc.sql("select count(*) from users where id = ?").param(userId).query(Integer.class).single();
            if (n == 0) {
                throw new ApiException(ErrorCode.NOT_FOUND);
            }
            return;
        }
        List<Object> params = new ArrayList<>();
        params.add(userId);
        String sql = "select count(*) from user_roles ur join schools s on s.id = ur.school_id"
                + " join districts d on d.id = s.district_id where ur.user_id = ? and ("
                + inClause("ur.school_id", scope.schoolIds(), params) + " or "
                + inClause("s.district_id", scope.districtIds(), params) + " or "
                + inClause("d.province_id", scope.provinceIds(), params) + ")";
        if (jdbc.sql(sql).params(params).query(Integer.class).single() == 0) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
    }

    private UserDetail detail(long userId) {
        List<UserRole> roles = jdbc.sql("""
                        select ur.id, r.code, ur.scope_type, coalesce(ur.school_id, ur.district_id, ur.province_id) as sid
                        from user_roles ur join roles r on r.id = ur.role_id where ur.user_id = ? order by ur.id""")
                .param(userId)
                .query((rs, n) -> new UserRole(Long.toString(rs.getLong(1)), rs.getString(2), rs.getString(3),
                        rs.getObject(4) == null ? null : Long.toString(rs.getLong(4))))
                .list();
        Instant now = Instant.now();
        return jdbc.sql("""
                        select id, username, display_name, phone, email, preferred_language, is_active, locked_until,
                               must_change_password, last_login_at, version from users where id = ?""")
                .param(userId)
                .query((rs, n) -> new UserDetail(Long.toString(rs.getLong("id")), rs.getString("username"),
                        rs.getString("display_name"), rs.getString("phone"), rs.getString("email"),
                        rs.getString("preferred_language").trim(), rs.getBoolean("is_active"),
                        isLocked(rs.getTimestamp("locked_until"), now), rs.getBoolean("must_change_password"),
                        rs.getTimestamp("last_login_at") == null ? null : rs.getTimestamp("last_login_at").toInstant(),
                        rs.getInt("version"), roles))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private static boolean isLocked(java.sql.Timestamp lockedUntil, Instant now) {
        return lockedUntil != null && lockedUntil.toInstant().isAfter(now);
    }

    /** Like {@link #change} for an optional text: blank ("") clears it (stored as null). */
    private static String clearable(String field, String before, String requested, Map<String, Object> oldData,
            Map<String, Object> newData) {
        if (requested != null && requested.isBlank()) {
            if (before == null) {
                return null;
            }
            oldData.put(field, "phone".equals(field) ? PiiMask.maskPhone(before) : before);
            newData.put(field, null);
            return null;
        }
        return change(field, before, requested, oldData, newData);
    }

    private static <T> T change(String field, T before, T requested, Map<String, Object> oldData,
            Map<String, Object> newData) {
        if (requested == null || Objects.equals(before, requested)) {
            return before;
        }
        oldData.put(field, "phone".equals(field) ? PiiMask.maskPhone((String) before) : before);
        newData.put(field, "phone".equals(field) ? PiiMask.maskPhone((String) requested) : requested);
        return requested;
    }

    private static Map<String, Object> roleData(RoleSpec role) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("roleCode", role.roleCode());
        m.put("schoolId", role.schoolId());
        m.put("districtId", role.districtId());
        m.put("provinceId", role.provinceId());
        return m;
    }

    private static long nz(Long value) {
        return value == null ? 0L : value;
    }

    private static String inClause(String column, Set<Long> ids, List<Object> params) {
        if (ids.isEmpty()) {
            return "1 = 0";
        }
        StringBuilder sb = new StringBuilder(column).append(" in (");
        int i = 0;
        for (Long id : ids) {
            sb.append(i++ == 0 ? "?" : ", ?");
            params.add(id);
        }
        return sb.append(')').toString();
    }
}
