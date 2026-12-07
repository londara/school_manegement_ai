package kh.sms.auth.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.auth.security.PermissionVersions;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.RoleCatalog;
import kh.sms.shared.security.RoleCatalogService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 역할·권한 API: 역할 목록, 권한 목록, 역할의 권한 교체 (코드 수정 없이).
 * Roles and permissions: list roles, list permissions, replace a role's permissions without code changes.
 */
// req: FR-ADM-003, API-REF-04..06
@Tag(name = "04 Roles and permissions", description = "Role catalog and permissions (API-REF)")
@RestController
@RequestMapping("/api/v1")
public class RoleAdminController {

    /**
     * 역할 항목.
     * Role item.
     *
     * @param id          role ID
     * @param code        code
     * @param nameKh      Khmer name
     * @param nameEn      English name
     * @param scopeType   required scope
     * @param rank        rank
     * @param permissions permission codes
     */
    public record RoleItem(String id, String code, String nameKh, String nameEn, String scopeType, int rank,
            List<String> permissions) {
    }

    /**
     * 권한 항목.
     * Permission item.
     *
     * @param id          permission ID
     * @param code        code
     * @param description description
     */
    public record PermissionItem(String id, String code, String description) {
    }

    /**
     * 역할 권한 교체 요청.
     * Replace a role's permissions.
     *
     * @param permissionCodes the new permission set
     */
    public record RolePermissionsRequest(@NotNull Set<String> permissionCodes) {
    }

    private final AccessGuard guard;
    private final RoleCatalogService catalog;
    private final JdbcClient jdbc;
    private final PermissionVersions versions;
    private final AuditService audit;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param guard    access guard
     * @param catalog  role catalog
     * @param jdbc     JDBC client
     * @param versions permission versions
     * @param audit    audit log
     */
    public RoleAdminController(AccessGuard guard, RoleCatalogService catalog, JdbcClient jdbc,
            PermissionVersions versions, AuditService audit) {
        this.guard = guard;
        this.catalog = catalog;
        this.jdbc = jdbc;
        this.versions = versions;
        this.audit = audit;
    }

    /**
     * 역할 목록.
     * Lists roles.
     *
     * @return roles
     */
    // req: API-REF-04
    @GetMapping("/roles")
    public List<RoleItem> roles() {
        guard.require("USER_MANAGE");
        return catalog.load().roles().values().stream()
                .sorted((a, b) -> Integer.compare(a.id(), b.id()))
                .map(r -> new RoleItem(Integer.toString(r.id()), r.code(), r.nameKh(), r.nameEn(), r.scopeType(),
                        r.rank(), r.permissions()))
                .toList();
    }

    /**
     * 권한 목록.
     * Lists permission codes.
     *
     * @return permissions
     */
    // req: API-REF-05
    @GetMapping("/permissions")
    public List<PermissionItem> permissions() {
        guard.require("SYSTEM_ADMIN");
        return jdbc.sql("select id, code, description from permissions order by id")
                .query((rs, n) -> new PermissionItem(Integer.toString(rs.getInt(1)), rs.getString(2), rs.getString(3)))
                .list();
    }

    /**
     * 역할의 권한을 교체한다. 슈퍼 관리자 역할은 바꿀 수 없다 (잠김 방지).
     * Replaces the permissions of a role. The super admin role cannot be changed (avoids locking everyone out).
     *
     * @param roleId role ID
     * @param body   new permission codes
     * @return the role
     */
    // req: FR-ADM-003, API-REF-06
    @PutMapping("/roles/{roleId}/permissions")
    @Transactional
    public RoleItem replacePermissions(@PathVariable int roleId, @Valid @RequestBody RolePermissionsRequest body) {
        guard.require("SYSTEM_ADMIN");
        RoleCatalog.RoleInfo role = catalog.load().roles().values().stream().filter(r -> r.id() == roleId)
                .findFirst().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if ("SUPER_ADMIN".equals(role.code())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        Map<String, Integer> known = new LinkedHashMap<>();
        jdbc.sql("select code, id from permissions").query((rs, n) -> known.put(rs.getString(1), rs.getInt(2))).list();
        for (String code : body.permissionCodes()) {
            if (!known.containsKey(code)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                        List.of(FieldViolation.of("permissionCodes", FieldErrorCode.INVALID_VALUE)), Map.of());
            }
        }
        jdbc.sql("delete from role_permissions where role_id = ?").param(roleId).update();
        for (String code : body.permissionCodes()) {
            jdbc.sql("insert into role_permissions (role_id, permission_id) values (?, ?)")
                    .param(roleId).param(known.get(code)).update();
        }
        List<Long> affected = jdbc.sql("select distinct user_id from user_roles where role_id = ?")
                .param(roleId).query(Long.class).list();
        versions.bump(affected);
        audit.record(AuditEntry.of("UPDATE", "role_permissions", (long) roleId, null,
                Map.of("permissions", new TreeSet<>(role.permissions())),
                Map.of("permissions", new TreeSet<>(body.permissionCodes()))));
        catalog.evict();
        RoleCatalog.RoleInfo updated = catalog.load().get(role.code());
        return new RoleItem(Integer.toString(updated.id()), updated.code(), updated.nameKh(), updated.nameEn(),
                updated.scopeType(), updated.rank(), updated.permissions());
    }
}
