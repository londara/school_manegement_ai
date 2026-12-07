package kh.sms.auth.security;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUserAuthentication;
import kh.sms.shared.security.RoleCatalogService;
import kh.sms.shared.security.RoleGrant;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * 검증된 JWT → {@link CurrentUser}. 권한 버전이 다르면 거부.
 * Turns a verified JWT into the {@link CurrentUser}; rejects tokens with an outdated permission version.
 */
// req: FR-AUTH-004, ADR-006 #7, API §4
@Component
public class CurrentUserConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private final PermissionVersions versions;
    private final RoleCatalogService catalog;

    /**
     * 생성자.
     * Creates the converter.
     *
     * @param versions permission versions
     * @param catalog  role catalog
     */
    public CurrentUserConverter(PermissionVersions versions, RoleCatalogService catalog) {
        this.versions = versions;
        this.catalog = catalog;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        long userId = Long.parseLong(jwt.getSubject());
        Object pv = jwt.getClaim("pv");
        if (!(pv instanceof Number n) || versions.current(userId) != n.intValue()) {
            throw new StaleTokenException();
        }
        List<RoleGrant> roles = roles(jwt);
        String family = jwt.getClaimAsString("sf");
        CurrentUser user = new CurrentUser(userId, jwt.getClaimAsString("un"), roles,
                catalog.load().permissionsOf(roles), Boolean.TRUE.equals(jwt.getClaim("mcp")),
                family == null ? null : UUID.fromString(family));
        return new CurrentUserAuthentication(user);
    }

    private static List<RoleGrant> roles(Jwt jwt) {
        Object claim = jwt.getClaim("roles");
        List<RoleGrant> out = new ArrayList<>();
        if (claim instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    String id = String.valueOf(m.get("id"));
                    out.add(new RoleGrant(String.valueOf(m.get("c")), String.valueOf(m.get("s")),
                            id.isEmpty() || "null".equals(id) ? null : Long.valueOf(id)));
                }
            }
        }
        return out;
    }
}
