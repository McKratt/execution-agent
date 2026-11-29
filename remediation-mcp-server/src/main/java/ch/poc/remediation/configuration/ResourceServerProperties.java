package ch.poc.remediation.configuration;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * What the resource server needs besides the standard {@code spring.security.oauth2.resourceserver.jwt.*} keys
 * (issuer, JWKS, audiences).
 *
 * @param clientId          the client of this server: its client roles (in {@code resource_access.<clientId>.roles})
 *                          are the permissions
 * @param authorizedParties the clients (claim {@code azp}) whose tokens are accepted, to refuse tokens obtained by
 *                          another application of the realm even when they carry this server's audience
 */
@ConfigurationProperties("remediation.idp")
record ResourceServerProperties(@DefaultValue("remediation-mcp-server") String clientId,
        @DefaultValue("frontend") List<String> authorizedParties) {

    ResourceServerProperties {
        authorizedParties = List.copyOf(authorizedParties);
        if (authorizedParties.isEmpty()) {
            throw new IllegalArgumentException("remediation.idp.authorized-parties must not be empty");
        }
    }
}
