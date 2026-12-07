package kh.sms.auth.security;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kh.sms.auth.domain.Account;
import kh.sms.shared.security.JwtKeys;
import kh.sms.shared.security.SecurityProperties;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/**
 * 액세스 토큰 발급 (ES256, 15분).
 * Issues the access token, a JWT signed with ES256 and valid for 15 minutes (ADR-006 #2).
 *
 * <p>Claims: {@code sub} (user ID), {@code un} (username), {@code pv} (permission version),
 * {@code mcp} (must change password), {@code sf} (session family), {@code roles} ({@code c} code,
 * {@code s} scope type, {@code id} scope ID). Permissions are not in the token: they come from the cached
 * role catalog, so permission changes apply without new tokens.
 */
// req: FR-AUTH-004, NFR-SEC-AUTH, ADR-006
@Service
public class TokenService {

    private final JwtEncoder encoder;
    private final JwtKeys keys;
    private final SecurityProperties props;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param encoder JWT encoder
     * @param keys    signing keys
     * @param props   security settings
     */
    public TokenService(JwtEncoder encoder, JwtKeys keys, SecurityProperties props) {
        this.encoder = encoder;
        this.keys = keys;
        this.props = props;
    }

    /**
     * 계정의 액세스 토큰을 만든다.
     * Creates an access token for an account.
     *
     * @param account account
     * @param family  session family of the device
     * @return the signed token
     */
    // req: FR-AUTH-004
    public String issue(Account account, UUID family) {
        Instant now = Instant.now();
        List<Map<String, String>> roles = account.roles().stream().map(r -> {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("c", r.roleCode());
            m.put("s", r.scopeType());
            m.put("id", r.scopeId() == null ? "" : r.scopeId().toString());
            return m;
        }).toList();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(props.jwt().issuer())
                .subject(Long.toString(account.id()))
                .issuedAt(now)
                .expiresAt(now.plus(props.jwt().accessTtl()))
                .claim("un", account.username())
                .claim("pv", account.permissionVersion())
                .claim("mcp", account.mustChangePassword())
                .claim("sf", family.toString())
                .claim("roles", roles)
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.ES256).keyId(keys.keyId()).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
