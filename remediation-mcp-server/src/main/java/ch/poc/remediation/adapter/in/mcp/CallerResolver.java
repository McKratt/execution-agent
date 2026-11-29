package ch.poc.remediation.adapter.in.mcp;

import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.Role;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Builds the {@link Caller} from the authentication that Spring Security established for the HTTP request. The
 * identity is read here and nowhere else on the way in: never from the arguments of a tool, from {@code _meta} or
 * from the transport context. Only identifiers are copied, not the token.
 */
final class CallerResolver {

    private static final String ROLE_PREFIX = "ROLE_";

    Optional<Caller> current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)
                || !jwtAuthentication.isAuthenticated()) {
            return Optional.empty();
        }
        Jwt jwt = jwtAuthentication.getToken();
        var subject = jwt.getSubject();
        if (subject == null || subject.isBlank()) {
            return Optional.empty();
        }
        var roles = jwtAuthentication.getAuthorities().stream()
            .map(GrantedAuthority::getAuthority)
            .filter(authority -> authority.startsWith(ROLE_PREFIX))
            .map(authority -> Role.fromName(authority.substring(ROLE_PREFIX.length())))
            .flatMap(Optional::stream)
            .collect(Collectors.toSet());
        return Optional.of(new Caller(subject, roles, jwt.getClaimAsString("azp"), jwt.getId()));
    }
}
