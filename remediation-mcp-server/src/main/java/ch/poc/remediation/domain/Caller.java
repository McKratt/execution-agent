package ch.poc.remediation.domain;

import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The authenticated user on whose behalf an action is requested. It carries identifiers only: the access token
 * never enters the domain or the application, so nothing here can leak it (the generated {@code toString} is safe).
 *
 * @param subject         the {@code sub} claim, never blank
 * @param roles           the roles granted to the subject (possibly none)
 * @param authorizedParty the {@code azp} claim (client that obtained the token), for the audit trail
 * @param tokenId         the {@code jti} claim (identifier of the token, not the token), for the audit trail
 */
public record Caller(String subject, Set<Role> roles, @Nullable String authorizedParty, @Nullable String tokenId) {

    public Caller {
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("subject must not be blank");
        }
        roles = Set.copyOf(roles);
    }
}
