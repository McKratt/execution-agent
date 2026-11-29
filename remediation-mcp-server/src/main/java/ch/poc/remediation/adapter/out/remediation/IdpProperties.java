package ch.poc.remediation.adapter.out.remediation;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.StringUtils;

/**
 * How the server authenticates to the identity provider for the RFC 8693 token exchange. The registration of the
 * OAuth2 client is built from these values in code: no {@code spring.security.oauth2.client.*} property is used.
 * Other {@code remediation.idp.*} values (such as the authorized parties) belong to the security configuration.
 *
 * @param tokenUri       token endpoint of the identity provider
 * @param clientId       confidential client of this server, with the standard token exchange enabled
 * @param clientSecret   its secret (environment variable, never a default)
 * @param targetAudience the single audience requested for the exchanged token
 */
@ConfigurationProperties("remediation.idp")
record IdpProperties(String tokenUri, @DefaultValue("remediation-mcp-server") String clientId, String clientSecret,
        @DefaultValue("remediation-api") String targetAudience, @DefaultValue("2s") Duration connectTimeout,
        @DefaultValue("5s") Duration readTimeout) {

    IdpProperties {
        requireText(tokenUri, "remediation.idp.token-uri (KEYCLOAK_TOKEN_URI)");
        requireText(clientId, "remediation.idp.client-id");
        requireText(clientSecret, "remediation.idp.client-secret (MCP_CLIENT_SECRET)");
        requireText(targetAudience, "remediation.idp.target-audience");
        if (!URI.create(tokenUri).isAbsolute()) {
            throw new IllegalArgumentException("remediation.idp.token-uri must be an absolute URI");
        }
        requirePositive(connectTimeout, "remediation.idp.connect-timeout");
        requirePositive(readTimeout, "remediation.idp.read-timeout");
    }

    private static void requireText(String value, String property) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException(property + " must be set");
        }
    }

    static void requirePositive(Duration value, String property) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(property + " must be positive");
        }
    }

    /** The secret must never reach a log through the generated record text. */
    @Override
    public String toString() {
        return "IdpProperties[tokenUri=" + tokenUri + ", clientId=" + clientId + ", clientSecret=***]";
    }
}
