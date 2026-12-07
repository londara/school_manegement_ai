package kh.sms.shared.security;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * 역할 카탈로그 로딩 (캐시 15분, 권한 변경 시 비움).
 * Loads the role catalog; cached ({@code roleCatalog}, 15 minutes) and evicted when permissions change.
 */
// req: FR-ADM-003, API §6.3 (permissions cached 15 min), ADR-003
@Service
public class RoleCatalogService {

    /** Cache name. */
    public static final String CACHE = "roleCatalog";

    private final JdbcClient jdbc;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc JDBC client
     */
    public RoleCatalogService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 카탈로그를 읽는다.
     * Returns the catalog.
     *
     * @return the role catalog
     */
    // req: FR-ADM-003
    @Cacheable(cacheNames = CACHE, key = "'all'")
    public RoleCatalog load() {
        Map<String, List<String>> perms = new LinkedHashMap<>();
        jdbc.sql("""
                select r.code as role_code, p.code as perm_code
                from role_permissions rp
                join roles r on r.id = rp.role_id
                join permissions p on p.id = rp.permission_id
                order by r.code, p.code""")
                .query((rs, n) -> {
                    perms.computeIfAbsent(rs.getString("role_code"), k -> new ArrayList<>())
                            .add(rs.getString("perm_code"));
                    return null;
                }).list();
        Map<String, RoleCatalog.RoleInfo> roles = new LinkedHashMap<>();
        jdbc.sql("select id, code, name_kh, name_en, scope_type, role_rank from roles order by id")
                .query((rs, n) -> {
                    String code = rs.getString("code");
                    roles.put(code, new RoleCatalog.RoleInfo(rs.getInt("id"), code, rs.getString("name_kh"),
                            rs.getString("name_en"), rs.getString("scope_type"), rs.getInt("role_rank"),
                            List.copyOf(perms.getOrDefault(code, List.of()))));
                    return null;
                }).list();
        return new RoleCatalog(Map.copyOf(roles));
    }

    /**
     * 캐시를 비운다 (권한 변경 후).
     * Clears the cached catalog (after a permission change).
     */
    // req: API-REF-06
    @CacheEvict(cacheNames = CACHE, allEntries = true)
    public void evict() {
        // annotation does the work
    }
}
