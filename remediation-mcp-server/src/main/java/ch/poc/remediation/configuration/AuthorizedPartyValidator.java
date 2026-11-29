package ch.poc.remediation.configuration;

import java.util.Collection;
import java.util.Set;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Accepts only tokens obtained by a known client ({@code azp} claim). The audience check alone is not enough: any
 * client of the realm that is given an audience mapper for this server would otherwise get a token accepted.
 */
final class AuthorizedPartyValidator implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2TokenValidatorResult FAILURE = OAuth2TokenValidatorResult
        .failure(new OAuth2Error("invalid_token", "The authorized party is not accepted.", null));

    private final Set<String> authorizedParties;

    AuthorizedPartyValidator(Collection<String> authorizedParties) {
        this.authorizedParties = Set.copyOf(authorizedParties);
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        var azp = jwt.getClaim("azp");
        return azp instanceof String authorizedParty && this.authorizedParties.contains(authorizedParty)
                ? OAuth2TokenValidatorResult.success() : FAILURE;
    }
}
