package ch.poc.remediation.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class AuthorizedPartyValidatorTest {

    private final AuthorizedPartyValidator validator = new AuthorizedPartyValidator(List.of("frontend"));

    private static Jwt jwt(Object azp) {
        var builder = Jwt.withTokenValue("t").header("alg", "RS256").subject("alice").issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(60));
        if (azp != null) {
            builder.claim("azp", azp);
        }
        return builder.build();
    }

    @Test
    void should_accept_the_token_when_the_authorized_party_is_listed() {
        assertThat(validator.validate(jwt("frontend")).hasErrors()).isFalse();
    }

    @Test
    void should_refuse_the_token_when_the_authorized_party_is_not_listed_missing_or_not_a_string() {
        assertThat(validator.validate(jwt("other-app")).hasErrors()).isTrue();
        assertThat(validator.validate(jwt(null)).hasErrors()).isTrue();
        assertThat(validator.validate(jwt(List.of("frontend"))).hasErrors()).isTrue();
    }
}
