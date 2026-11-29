package ch.poc.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import ch.poc.remediation.support.FakeServers;
import ch.poc.remediation.support.IntegrationTest;
import ch.poc.remediation.support.TestTokens;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jwt.JWTClaimsSet;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.wiremock.spring.InjectWireMock;

/**
 * The server only accepts what it should: signature, issuer, audience, expiry and authorized party are checked, the
 * token is read from the Authorization header only, and an unauthenticated request gets a 401 that points to the
 * protected resource metadata (RFC 9728).
 */
@IntegrationTest
class ResourceServerSecurityIT {

    /** A MODERN request (MCP 2026-07-28): no initialize, the protocol version and capabilities travel in _meta. */
    private static final String DISCOVER = """
            {"jsonrpc":"2.0","id":1,"method":"server/discover","params":{"_meta":{\
            "io.modelcontextprotocol/protocolVersion":"2026-07-28","io.modelcontextprotocol/clientCapabilities":{}%s}}}""";

    @InjectWireMock(IntegrationTest.IDP)
    WireMockServer idp;

    @Autowired
    RestTestClient client;

    @Value("${keycloak.base-url}")
    String idpBaseUrl;

    TestTokens tokens;

    @BeforeEach
    void fake_identity_provider_serves_its_keys() {
        FakeServers.identityProvider(idp);
        tokens = new TestTokens(idpBaseUrl + FakeServers.REALM_PATH);
    }

    private int statusWithBearer(String token) {
        return client.post()
            .uri("/mcp")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", "server/discover")
            .contentType(MediaType.APPLICATION_JSON)
            .body(DISCOVER.formatted(""))
            .exchange()
            .returnResult()
            .getStatus()
            .value();
    }

    static Stream<Arguments> rejectedTokens() {
        var now = Instant.now();
        return Stream.of(
                Arguments.of("audience is missing",
                        (Function<TestTokens, String>) t -> t.with("alice", "operator", c -> c.audience((List<String>) null))),
                Arguments.of("audience is another client",
                        (Function<TestTokens, String>) t -> t.with("alice", "operator", c -> c.audience(List.of("other-app")))),
                Arguments.of("audience is the target API (the exchanged token replayed)",
                        (Function<TestTokens, String>) t -> t.downstream("alice")),
                Arguments.of("audience is the target API even with the same azp as the frontend",
                        (Function<TestTokens, String>) t -> t.with("alice", "operator",
                                c -> c.audience(List.of(TestTokens.TARGET_CLIENT)))),
                Arguments.of("authorized party is not in the allowlist",
                        (Function<TestTokens, String>) t -> t.with("alice", "operator", c -> c.claim("azp", "other-app"))),
                Arguments.of("authorized party is missing",
                        (Function<TestTokens, String>) t -> t.with("alice", "operator", c -> c.claim("azp", null))),
                Arguments.of("issuer is wrong",
                        (Function<TestTokens, String>) t -> t.with("alice", "operator", c -> c.issuer("http://evil.example/realms/remediation"))),
                Arguments.of("exp is missing",
                        (Function<TestTokens, String>) t -> t.with("alice", "operator", c -> c.expirationTime(null))),
                Arguments.of("token is expired",
                        (Function<TestTokens, String>) t -> t.with("alice", "operator",
                                c -> c.expirationTime(Date.from(now.minusSeconds(3600))))),
                Arguments.of("token is not valid yet",
                        (Function<TestTokens, String>) t -> t.with("alice", "operator",
                                c -> c.notBeforeTime(Date.from(now.plusSeconds(3600))))),
                Arguments.of("signed by another key with the same key id",
                        (Function<TestTokens, String>) t -> t.signedByAnotherKeyWithTheSameKeyId(t.validClaims("alice", "operator").build())),
                Arguments.of("signed by another key with another key id",
                        (Function<TestTokens, String>) t -> t.signedByAnotherKey(t.validClaims("alice", "operator").build())),
                Arguments.of("algorithm is HS256",
                        (Function<TestTokens, String>) t -> t.hs256(t.validClaims("alice", "operator").build())),
                Arguments.of("algorithm is none",
                        (Function<TestTokens, String>) t -> t.unsecured(t.validClaims("alice", "operator").build())),
                Arguments.of("signature is stripped",
                        (Function<TestTokens, String>) t -> t.valid("alice", "operator").replaceAll("\\.[^.]+$", ".")),
                Arguments.of("token is garbage",
                        (Function<TestTokens, String>) t -> "not-a-jwt"));
    }

    @Test
    void should_accept_the_token_when_everything_is_right() {
        assertThat(statusWithBearer(tokens.valid("alice", "operator"))).isEqualTo(200);
    }

    @Test
    void should_accept_the_token_when_it_has_no_role_at_all() {
        // Authentication is not authorization: a token without role is authenticated and then DENIED by the policy.
        assertThat(statusWithBearer(tokens.valid("nobody"))).isEqualTo(200);
    }

    @ParameterizedTest(name = "401 when the {0}")
    @MethodSource("rejectedTokens")
    void should_answer_401_when_the_token_is_not_acceptable(String reason, Function<TestTokens, String> token) {
        assertThat(statusWithBearer(token.apply(tokens))).as(reason).isEqualTo(401);
    }

    @Test
    void should_answer_401_when_the_authorization_header_is_missing() {
        client.post()
            .uri("/mcp")
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", "server/discover")
            .contentType(MediaType.APPLICATION_JSON)
            .body(DISCOVER.formatted(""))
            .exchange()
            .expectStatus()
            .isUnauthorized();
    }

    @Test
    void should_answer_401_when_the_scheme_is_not_bearer() {
        client.post()
            .uri("/mcp")
            .header(HttpHeaders.AUTHORIZATION, "Basic " + tokens.valid("alice", "operator"))
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", "server/discover")
            .contentType(MediaType.APPLICATION_JSON)
            .body(DISCOVER.formatted(""))
            .exchange()
            .expectStatus()
            .isUnauthorized();
    }

    @Test
    void should_answer_401_when_the_valid_token_is_only_in_the_query_string() {
        client.post()
            .uri("/mcp?access_token=" + tokens.valid("alice", "operator"))
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", "server/discover")
            .contentType(MediaType.APPLICATION_JSON)
            .body(DISCOVER.formatted(""))
            .exchange()
            .expectStatus()
            .isUnauthorized();
    }

    @Test
    void should_answer_401_when_the_valid_token_is_only_in_a_form_body() {
        client.post()
            .uri("/mcp")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body("access_token=" + tokens.valid("alice", "operator"))
            .exchange()
            .expectStatus()
            .isUnauthorized();
    }

    @Test
    void should_answer_401_when_the_valid_token_is_only_in_the_meta_of_the_request() {
        var meta = ",\"authorization\":\"Bearer %s\",\"token\":\"%s\""
            .formatted(tokens.valid("alice", "operator"), tokens.valid("alice", "operator"));
        client.post()
            .uri("/mcp")
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", "server/discover")
            .contentType(MediaType.APPLICATION_JSON)
            .body(DISCOVER.formatted(meta))
            .exchange()
            .expectStatus()
            .isUnauthorized();
    }

    @Test
    void should_point_to_the_protected_resource_metadata_when_the_answer_is_401() {
        client.post()
            .uri("/mcp")
            .contentType(MediaType.APPLICATION_JSON)
            .body(DISCOVER.formatted(""))
            .exchange()
            .expectStatus()
            .isUnauthorized()
            .expectHeader()
            .value(HttpHeaders.WWW_AUTHENTICATE, header -> assertThat(header).startsWith("Bearer")
                .contains("resource_metadata=\"http://localhost:")
                .contains("/.well-known/oauth-protected-resource\""));
    }

    @Test
    void should_serve_the_protected_resource_metadata_without_authentication() {
        client.get()
            .uri("/.well-known/oauth-protected-resource")
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody()
            .jsonPath("$.resource").isNotEmpty()
            .jsonPath("$.authorization_servers[0]").isEqualTo(idpBaseUrl + FakeServers.REALM_PATH)
            .jsonPath("$.bearer_methods_supported.length()").isEqualTo(1)
            .jsonPath("$.bearer_methods_supported[0]").isEqualTo("header")
            .jsonPath("$.tls_client_certificate_bound_access_tokens").isEqualTo(false);
    }

    @Test
    void should_expose_only_the_health_endpoint_when_actuator_is_asked() {
        client.get().uri("/actuator/health").exchange().expectStatus().isOk();
        client.get().uri("/actuator/env").exchange().expectStatus().isUnauthorized();
        client.get()
            .uri("/actuator/env")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.valid("alice", "operator"))
            .exchange()
            .expectStatus()
            .isNotFound();
        client.get().uri("/actuator/heapdump").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void should_have_no_session_cookie_when_a_request_is_authenticated() {
        client.post()
            .uri("/mcp")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.valid("alice", "operator"))
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", "server/discover")
            .contentType(MediaType.APPLICATION_JSON)
            .body(DISCOVER.formatted(""))
            .exchange()
            .expectHeader()
            .doesNotExist(HttpHeaders.SET_COOKIE);
    }
}
