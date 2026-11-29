package ch.poc.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import ch.poc.remediation.support.KeycloakAvailability;
import ch.poc.remediation.support.KeycloakClient;
import ch.poc.remediation.support.KeycloakContainers;
import com.nimbusds.jose.JOSEObjectType;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * The realm itself, against a real Keycloak in a container, without Spring: what the token of a user looks like,
 * and what the RFC 8693 exchange of the server gives. It isolates a realm defect from a server defect.
 * Needs Docker: skipped without it, FAILS with {@code -Drequire.docker=true} (see {@link KeycloakAvailability}).
 */
@ExtendWith(KeycloakAvailability.class)
class RealmTokenExchangeIT {

    private static final String ACCESS_TOKEN = "urn:ietf:params:oauth:token-type:access_token";
    private static final String SERVER = "remediation-mcp-server";

    private static KeycloakClient keycloak;
    private static String issuer;

    @BeforeAll
    static void start_keycloak() {
        var container = KeycloakContainers.shared();
        issuer = container.getIssuerUrl(KeycloakContainers.REALM);
        keycloak = new KeycloakClient(container.getTokenEndpoint(KeycloakContainers.REALM));
    }

    @Test
    void should_issue_the_user_token_with_the_server_audience_and_the_client_roles_when_alice_logs_in() throws Exception {
        // Act
        var token = keycloak.login("frontend", "alice", "alice");
        var header = KeycloakClient.parse(token).getHeader();
        var claims = KeycloakClient.claims(token);

        // Assert
        assertThat(claims.getIssuer()).isEqualTo(issuer);
        assertThat(claims.getAudience()).contains(SERVER);
        assertThat(claims.getStringClaim("azp")).isEqualTo("frontend");
        assertThat(claims.getSubject()).isNotBlank();
        assertThat(claims.getJWTID()).as("jti is present for the audit trail").isNotBlank();
        assertThat(claims.getExpirationTime()).isNotNull();
        assertThat(clientRoles(claims.getClaim("resource_access"))).containsExactly("operator");
        // typ of the JOSE header: Spring Security's default JwtTypeValidator accepts "JWT" or none
        assertThat(header.getType()).as("typ header of a Keycloak access token")
            .isIn(null, JOSEObjectType.JWT);
    }

    @Test
    void should_give_bob_the_viewer_role_only() {
        // Act
        var claims = KeycloakClient.claims(keycloak.login("frontend", "bob", "bob"));

        // Assert
        assertThat(clientRoles(claims.getClaim("resource_access"))).containsExactly("viewer");
    }

    @Test
    void should_exchange_the_user_token_for_a_token_of_the_target_audience_only() throws Exception {
        // Arrange
        var subject = keycloak.login("frontend", "alice", "alice");
        var subjectClaims = KeycloakClient.claims(subject);

        // Act
        var answer = keycloak.exchange(subject, ACCESS_TOKEN, "remediation-api", SERVER,
                KeycloakContainers.CLIENT_SECRET);

        // Assert
        assertThat(answer.status().value()).as(() -> describe(answer)).isEqualTo(200);
        var exchanged = answer.accessToken();
        var claims = KeycloakClient.claims(exchanged);
        assertThat(exchanged).isNotEqualTo(subject);
        // Keycloak writes a single audience as a string, several as an array: read it with an API that handles both
        assertThat(claims.getAudience()).containsExactly("remediation-api");
        assertThat(claims.getSubject()).isEqualTo(subjectClaims.getSubject());
        assertThat(claims.getStringClaim("azp")).isEqualTo(SERVER);
        assertThat(claims.getIssuer()).isEqualTo(issuer);
        assertThat(claims.getExpirationTime()).isBeforeOrEqualTo(subjectClaims.getExpirationTime());
        assertThat(claims.getAudience()).doesNotContain(SERVER);
    }

    @Test
    void should_keep_the_identity_of_bob_when_bob_token_is_exchanged() throws Exception {
        // Arrange
        var subject = keycloak.login("frontend", "bob", "bob");

        // Act
        var answer = keycloak.exchange(subject, ACCESS_TOKEN, "remediation-api", SERVER,
                KeycloakContainers.CLIENT_SECRET);

        // Assert
        assertThat(answer.status().value()).as(() -> describe(answer)).isEqualTo(200);
        assertThat(KeycloakClient.claims(answer.accessToken()).getSubject())
            .isEqualTo(KeycloakClient.claims(subject).getSubject());
    }

    @Test
    void should_refuse_the_exchange_when_the_subject_token_type_is_jwt() {
        // Arrange: Spring Security sends ...:jwt for a Jwt; Keycloak's standard exchange only takes access tokens
        var subject = keycloak.login("frontend", "alice", "alice");

        // Act
        var answer = keycloak.exchange(subject, "urn:ietf:params:oauth:token-type:jwt", "remediation-api", SERVER,
                KeycloakContainers.CLIENT_SECRET);

        // Assert
        assertThat(answer.status().is4xxClientError()).as(() -> describe(answer)).isTrue();
    }

    @Test
    void should_refuse_the_exchange_when_the_client_secret_is_wrong() {
        // Arrange
        var subject = keycloak.login("frontend", "alice", "alice");

        // Act
        var answer = keycloak.exchange(subject, ACCESS_TOKEN, "remediation-api", SERVER, "not-the-secret");

        // Assert
        assertThat(answer.status().value()).as(() -> describe(answer)).isEqualTo(401);
    }

    @Test
    void should_refuse_the_exchange_when_the_token_comes_from_an_app_that_is_not_for_this_server() {
        // Arrange: other-app's token does not have the server in its audience
        var other = keycloak.login("other-app", "alice", "alice");

        // Act
        var answer = keycloak.exchange(other, ACCESS_TOKEN, "remediation-api", SERVER,
                KeycloakContainers.CLIENT_SECRET);

        // Assert
        assertThat(KeycloakClient.claims(other).getAudience()).doesNotContain(SERVER);
        assertThat(answer.status().is4xxClientError()).as(() -> describe(answer)).isTrue();
    }

    @Test
    void should_refuse_the_exchange_when_the_audience_is_not_a_client_of_the_realm() {
        // Arrange
        var subject = keycloak.login("frontend", "alice", "alice");

        // Act
        var answer = keycloak.exchange(subject, ACCESS_TOKEN, "nobody-here", SERVER,
                KeycloakContainers.CLIENT_SECRET);

        // Assert
        assertThat(answer.status().is4xxClientError()).as(() -> describe(answer)).isTrue();
    }

    /** Status and the OAuth2 error fields of an answer (no token): enough to read a failure in a CI log. */
    private static String describe(KeycloakClient.Answer answer) {
        return "status=" + answer.status().value() + " error=" + answer.body().get("error") + " error_description="
                + answer.body().get("error_description");
    }

    @Test
    void should_give_rogue_app_a_token_with_the_server_audience_but_another_authorized_party() throws Exception {
        // Act
        var claims = KeycloakClient.claims(keycloak.login("rogue-app", "alice", "alice"));

        // Assert: this is the token that only the authorized-party check of the server stops
        assertThat(claims.getAudience()).contains(SERVER);
        assertThat(claims.getStringClaim("azp")).isEqualTo("rogue-app");
    }

    @SuppressWarnings("unchecked")
    private static List<String> clientRoles(Object resourceAccess) {
        var client = (Map<String, Object>) ((Map<String, Object>) resourceAccess).get(SERVER);
        return (List<String>) client.get("roles");
    }
}
