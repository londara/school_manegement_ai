package kh.sms.auth.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import java.util.ArrayList;
import java.util.List;
import kh.sms.shared.config.AppProperties;
import kh.sms.shared.security.JwtKeys;
import kh.sms.shared.security.SecurityProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * 토큰 서명/검증·비밀번호 해시 빈.
 * Beans for signing / verifying access tokens (ES256) and hashing passwords (Argon2id).
 */
// req: NFR-SEC-AUTH, ADR-006 #1–2
@Configuration(proxyBeanMethods = false)
public class JwtConfig {

    /**
     * 서명 키.
     * Signing keys.
     *
     * @param props security settings
     * @param app   process settings: the worker issues no tokens and gets no signing key (SEC-03)
     * @return the keys
     */
    @Bean
    public JwtKeys jwtKeys(SecurityProperties props, AppProperties app) {
        return JwtKeys.from(props.jwt(), app.process() != AppProperties.ProcessType.WORKER);
    }

    /**
     * ES256 토큰 서명기.
     * ES256 token encoder.
     *
     * @param keys signing keys
     * @return the encoder
     */
    @Bean
    public JwtEncoder jwtEncoder(JwtKeys keys) {
        ECKey jwk = new ECKey.Builder(Curve.P_256, keys.publicKey())
                .privateKey(keys.privateKey()).keyID(keys.keyId()).build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
    }

    /**
     * ES256 토큰 검증기 (서명 + 만료 + 발급자).
     * ES256 token decoder: checks signature, expiry and issuer; only ES256 is accepted.
     *
     * @param keys  signing keys
     * @param props security settings
     * @return the decoder
     */
    @Bean
    public JwtDecoder jwtDecoder(JwtKeys keys, SecurityProperties props) {
        // KM-1: during a rotation the previous public key verifies the tokens it signed (picked by kid)
        List<JWK> verifying = new ArrayList<>();
        verifying.add(new ECKey.Builder(Curve.P_256, keys.publicKey()).keyID(keys.keyId()).build());
        if (keys.previousPublicKey() != null) {
            verifying.add(new ECKey.Builder(Curve.P_256, keys.previousPublicKey()).keyID(keys.previousKeyId()).build());
        }
        DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
        processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.ES256,
                new ImmutableJWKSet<>(new JWKSet(verifying))));
        processor.setJWTClaimsSetVerifier((claims, context) -> {
            // claims are validated by Spring's validators below
        });
        NimbusJwtDecoder decoder = new NimbusJwtDecoder(processor);
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(props.jwt().issuer()));
        return decoder;
    }

    /**
     * Argon2id 비밀번호 해시 (BR-057: 평문 저장 금지).
     * Argon2id password hashing; plain passwords are never stored (BR-057). At most {@code maxConcurrent} hashes
     * run at the same time, so a burst of logins cannot starve other requests ({@link BoundedPasswordEncoder}).
     *
     * @param props security settings
     * @return the encoder
     */
    @Bean
    public PasswordEncoder passwordEncoder(SecurityProperties props) {
        SecurityProperties.Password p = props.password();
        PasswordEncoder argon2 = new Argon2PasswordEncoder(16, 32, p.parallelism(), p.memoryKb(), p.iterations());
        int limit = BoundedPasswordEncoder.limit(p.maxConcurrent(), Runtime.getRuntime().availableProcessors());
        return new BoundedPasswordEncoder(argon2, limit, p.waitTimeout());
    }
}
