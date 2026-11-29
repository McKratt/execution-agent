package ch.poc.remediation.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Builds signed JWTs like Keycloak's, for tests that run without Keycloak. The key pair is generated once per JVM
 * and its public part is what the fake JWKS endpoint serves. Nothing here is a real credential.
 */
public final class TestTokens {

    public static final String KEY_ID = "test-key-1";
    public static final String SERVER_CLIENT = "remediation-mcp-server";
    public static final String TARGET_CLIENT = "remediation-api";

    private static final RSAKey KEY = generate(KEY_ID);
    private static final RSAKey OTHER_KEY = generate("other-key");

    private final String issuer;

    public TestTokens(String issuer) {
        this.issuer = issuer;
    }

    private static RSAKey generate(String kid) {
        try {
            return new RSAKeyGenerator(2048).keyID(kid).generate();
        }
        catch (JOSEException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** The public key set served by the fake identity provider. */
    public static String jwksJson() {
        return new JWKSet(KEY.toPublicJWK()).toString();
    }

    /** Claims of a valid access token of {@code sub} obtained by the client {@code frontend}. */
    public JWTClaimsSet.Builder validClaims(String sub, String... clientRoles) {
        var now = Instant.now();
        return new JWTClaimsSet.Builder().issuer(issuer)
            .subject(sub)
            .audience(List.of(SERVER_CLIENT, "account"))
            .claim("azp", "frontend")
            .jwtID(UUID.randomUUID().toString())
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plusSeconds(300)))
            .claim("resource_access", Map.of(SERVER_CLIENT, Map.of("roles", List.of(clientRoles))));
    }

    public String valid(String sub, String... clientRoles) {
        return sign(validClaims(sub, clientRoles).build());
    }

    public String with(String sub, String role, Consumer<JWTClaimsSet.Builder> change) {
        var claims = validClaims(sub, role);
        change.accept(claims);
        return sign(claims.build());
    }

    /** A token of the target audience, as the token exchange returns it: it must never be accepted by this server. */
    public String downstream(String sub) {
        var now = Instant.now();
        return sign(new JWTClaimsSet.Builder().issuer(issuer)
            .subject(sub)
            .audience(List.of(TARGET_CLIENT))
            .claim("azp", SERVER_CLIENT)
            .jwtID(UUID.randomUUID().toString())
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plusSeconds(300)))
            .build());
    }

    public String sign(JWTClaimsSet claims) {
        return signWith(KEY, KEY_ID, claims);
    }

    public String signedByAnotherKeyWithTheSameKeyId(JWTClaimsSet claims) {
        return signWith(OTHER_KEY, KEY_ID, claims);
    }

    public String signedByAnotherKey(JWTClaimsSet claims) {
        return signWith(OTHER_KEY, OTHER_KEY.getKeyID(), claims);
    }

    private static String signWith(RSAKey key, String kid, JWTClaimsSet claims) {
        try {
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        }
        catch (JOSEException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** HS256 token keyed with a made-up secret (an attacker who tries an algorithm confusion). */
    public String hs256(JWTClaimsSet claims) {
        try {
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(KEY_ID).build(), claims);
            jwt.sign(new MACSigner("0123456789-0123456789-0123456789-0123456789".getBytes()));
            return jwt.serialize();
        }
        catch (JOSEException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** Unsecured token: header {@code alg=none}, empty signature. */
    public String unsecured(JWTClaimsSet claims) {
        return new PlainJWT(claims).serialize();
    }
}
