package ch.poc.remediation.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class ClientRolesConverterTest {

    private final ClientRolesConverter converter = new ClientRolesConverter("remediation-mcp-server");

    private static Jwt jwtWith(String claim, Object value) {
        return Jwt.withTokenValue("t").header("alg", "RS256").claim(claim, value).subject("alice")
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
    }

    @Test
    void should_grant_the_roles_of_the_server_client_when_they_are_known() {
        // Arrange
        var jwt = jwtWith("resource_access", Map.of("remediation-mcp-server",
                Map.of("roles", List.of("operator", "viewer", "admin")), "account", Map.of("roles", List.of("manage-account"))));

        // Act + Assert
        assertThat(converter.convert(jwt)).extracting(Object::toString)
            .containsExactlyInAnyOrder("ROLE_OPERATOR", "ROLE_VIEWER");
    }

    @Test
    void should_ignore_the_roles_of_other_clients_and_the_realm_roles() {
        // Arrange
        var jwt = jwtWith("resource_access", Map.of("other-app", Map.of("roles", List.of("operator"))));

        // Act + Assert
        assertThat(converter.convert(jwt)).isEmpty();
        assertThat(converter.convert(jwtWith("realm_access", Map.of("roles", List.of("operator"))))).isEmpty();
    }

    @Test
    void should_ignore_the_scopes_when_the_token_has_no_role() {
        assertThat(converter.convert(jwtWith("scope", "operator remediation:write"))).isEmpty();
    }

    @Test
    void should_grant_nothing_when_the_claim_has_an_unexpected_shape() {
        assertThat(converter.convert(jwtWith("resource_access", "operator"))).isEmpty();
        assertThat(converter.convert(jwtWith("resource_access", Map.of("remediation-mcp-server", "operator")))).isEmpty();
        assertThat(converter.convert(jwtWith("resource_access", Map.of("remediation-mcp-server", Map.of("roles", "operator"))))).isEmpty();
        assertThat(converter.convert(jwtWith("resource_access", Map.of("remediation-mcp-server", Map.of("roles", List.of(1, 2)))))).isEmpty();
    }
}
