package ch.poc.remediation.configuration;

import ch.poc.remediation.domain.Role;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Turns the client roles of Keycloak ({@code resource_access.<clientId>.roles}) into the authorities
 * {@code ROLE_VIEWER} and {@code ROLE_OPERATOR}. Anything else is ignored: unknown roles, other clients' roles, a
 * claim of an unexpected shape. The scopes of the token grant nothing; the permissions come from the roles alone.
 */
final class ClientRolesConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    private final String clientId;

    ClientRolesConverter(String clientId) {
        this.clientId = clientId;
    }

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        if (!(jwt.getClaim("resource_access") instanceof Map<?, ?> resourceAccess)
                || !(resourceAccess.get(this.clientId) instanceof Map<?, ?> client)
                || !(client.get("roles") instanceof List<?> roles)) {
            return List.of();
        }
        return roles.stream()
            .filter(String.class::isInstance)
            .map(String.class::cast)
            .map(Role::fromName)
            .flatMap(java.util.Optional::stream)
            .distinct()
            .<GrantedAuthority>map(role -> new SimpleGrantedAuthority("ROLE_" + role.name()))
            .toList();
    }
}
