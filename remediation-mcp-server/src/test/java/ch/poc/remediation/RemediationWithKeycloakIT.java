package ch.poc.remediation;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.poc.remediation.support.FailureSummary;
import ch.poc.remediation.support.KeycloakAvailability;
import ch.poc.remediation.support.KeycloakClient;
import ch.poc.remediation.support.KeycloakContainers;
import ch.poc.remediation.support.McpTestClient;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.wiremock.spring.ConfigureWireMock;
import org.wiremock.spring.EnableWireMock;
import org.wiremock.spring.InjectWireMock;
import dasniko.testcontainers.keycloak.KeycloakContainer;

/**
 * End to end with a real Keycloak: the token of alice (obtained by the front-end client) goes through a real MCP
 * client to the server, which validates it against Keycloak's real keys, exchanges it with Keycloak, and calls the
 * fake third party with the exchanged token. Dry-run is off so that a change is a real POST.
 * Needs Docker: skipped without it, FAILS with {@code -Drequire.docker=true}.
 */
@ExtendWith({KeycloakAvailability.class, OutputCaptureExtension.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(RemediationWithKeycloakIT.KeycloakConfiguration.class)
@EnableWireMock(@ConfigureWireMock(name = "target", baseUrlProperties = "remediation.target.base-url"))
@TestPropertySource(properties = {
        "remediation.dry-run=false",
        "remediation.idp.client-secret=" + KeycloakContainers.CLIENT_SECRET})
class RemediationWithKeycloakIT {

    /**
     * The container is a bean so that it is part of the context. Keycloak has no {@code @ServiceConnection} in Spring
     * Boot (it only ships connection details for databases, brokers and the like), so the properties that point the
     * server at it are given by {@link #keycloakProperties}.
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class KeycloakConfiguration {

        // destroyMethod "": the container is shared by the whole test JVM, the context must not stop it on close.
        @Bean(destroyMethod = "")
        KeycloakContainer keycloak() {
            return KeycloakContainers.shared();
        }
    }

    @DynamicPropertySource
    static void keycloakProperties(DynamicPropertyRegistry registry) {
        // Only evaluated when the context is built, that is, when Docker is there (see KeycloakAvailability).
        var keycloak = KeycloakContainers.shared();
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri",
                () -> keycloak.getIssuerUrl(KeycloakContainers.REALM));
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                () -> keycloak.getJwksUri(KeycloakContainers.REALM));
        registry.add("remediation.idp.token-uri", () -> keycloak.getTokenEndpoint(KeycloakContainers.REALM));
    }

    @InjectWireMock("target")
    WireMockServer target;

    @LocalServerPort
    int port;

    @Autowired
    RestTestClient client;

    @Autowired
    KeycloakContainer keycloakContainer;

    KeycloakClient keycloak;

    @BeforeEach
    void fake_third_party() {
        keycloak = new KeycloakClient(keycloakContainer.getTokenEndpoint(KeycloakContainers.REALM));
        target.resetAll();
        for (var service : new String[] {"shop-api", "billing-api"}) {
            target.stubFor(get(urlEqualTo("/services/" + service + "/status")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"state\":\"RUNNING\",\"replicas\":2}")));
            for (var action : new String[] {"restart", "cache/clear", "scale"}) {
                target.stubFor(post(urlEqualTo("/services/" + service + "/" + action))
                    .willReturn(aResponse().withStatus(202)));
            }
        }
    }

    /** A tool call with this token: the MODERN client connects lazily, so the 401 comes with the first call. */
    private void callWith(String token) {
        try (var mcp = McpTestClient.connect(port, token)) {
            mcp.call("get_service_status", Map.of("service", "shop-api"));
        }
    }

    @Test
    void should_restart_with_a_token_of_the_target_audience_only_when_alice_is_an_operator(CapturedOutput output) throws Exception {
        // Arrange
        var alice = keycloak.login("frontend", "alice", "alice");
        var aliceClaims = KeycloakClient.claims(alice);

        // Act
        try (var mcp = McpTestClient.connect(port, alice)) {
            var reply = mcp.call("restart_service", Map.of("service", "shop-api"));

            // Assert
            assertThat(reply.outcome()).as(() -> FailureSummary.of(reply, output, target)).isEqualTo("DONE");
        }
        var requests = target.findAll(anyRequestedFor(anyUrl()));
        assertThat(requests).hasSize(1);
        var sent = requests.getFirst();
        assertThat(sent.getUrl()).isEqualTo("/services/shop-api/restart");
        var bearer = sent.getHeader("Authorization");
        assertThat(bearer).startsWith("Bearer ");
        var downstream = bearer.substring("Bearer ".length());
        var downstreamClaims = KeycloakClient.claims(downstream);
        assertThat(downstream).isNotEqualTo(alice);
        assertThat(downstreamClaims.getAudience()).containsExactly("remediation-api");
        assertThat(downstreamClaims.getSubject()).isEqualTo(aliceClaims.getSubject());
        assertThat(downstreamClaims.getStringClaim("azp")).isEqualTo("remediation-mcp-server");
        assertThat(downstreamClaims.getExpirationTime()).isBeforeOrEqualTo(aliceClaims.getExpirationTime());
        // the token of the user is nowhere in what the third party received
        assertThat(sent.getUrl() + sent.getBodyAsString() + sent.getHeaders().all()).doesNotContain(alice);
    }

    @Test
    void should_scale_and_read_the_status_when_alice_is_an_operator(CapturedOutput output) {
        // Arrange
        var alice = keycloak.login("frontend", "alice", "alice");

        // Act
        try (var mcp = McpTestClient.connect(port, alice)) {
            var scale = mcp.call("scale_service", Map.of("service", "billing-api", "replicas", 3));
            var status = mcp.call("get_service_status", Map.of("service", "billing-api"));

            // Assert
            assertThat(scale.outcome()).as(() -> FailureSummary.of(scale, output, target)).isEqualTo("DONE");
            assertThat(status.outcome()).as(() -> FailureSummary.of(status, output, target)).isEqualTo("DONE");
            assertThat(status.state()).isEqualTo("RUNNING");
            assertThat(status.replicas()).isEqualTo(2);
        }
        target.verify(1, postRequestedFor(urlEqualTo("/services/billing-api/scale"))
            .withRequestBody(equalTo("{\"replicas\":3}")));
    }

    @Test
    void should_deny_and_never_call_the_third_party_when_bob_is_a_viewer(CapturedOutput output) {
        // Arrange
        var bob = keycloak.login("frontend", "bob", "bob");

        // Act
        try (var mcp = McpTestClient.connect(port, bob)) {
            var restart = mcp.call("restart_service", Map.of("service", "shop-api"));
            var scale = mcp.call("scale_service", Map.of("service", "shop-api", "replicas", 2));

            // Assert
            assertThat(restart.outcome()).as(() -> FailureSummary.of(restart, output, target)).isEqualTo("DENIED");
            assertThat(scale.outcome()).as(() -> FailureSummary.of(scale, output, target)).isEqualTo("DENIED");
        }
        target.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void should_let_bob_read_the_status_when_bob_is_a_viewer(CapturedOutput output) {
        // Arrange
        var bob = keycloak.login("frontend", "bob", "bob");

        // Act
        try (var mcp = McpTestClient.connect(port, bob)) {
            var status = mcp.call("get_service_status", Map.of("service", "shop-api"));

            // Assert
            assertThat(status.outcome()).as(() -> FailureSummary.of(status, output, target)).isEqualTo("DONE");
        }
        assertThat(target.findAll(anyRequestedFor(anyUrl()))).hasSize(1);
    }

    @Test
    void should_answer_401_when_the_token_comes_from_another_application_of_the_realm() {
        // Arrange: other-app's token has no "remediation-mcp-server" in its audience
        var other = keycloak.login("other-app", "alice", "alice");

        // Act + Assert
        client.post()
            .uri("/mcp")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + other)
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .contentType(MediaType.APPLICATION_JSON)
            .body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")
            .exchange()
            .expectStatus()
            .isUnauthorized();
        assertThatThrownBy(() -> callWith(other)).isInstanceOf(RuntimeException.class);
        target.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void should_answer_401_when_the_exchanged_token_is_replayed_against_the_server() {
        // Arrange
        var alice = keycloak.login("frontend", "alice", "alice");
        var exchanged = keycloak.exchange(alice, "urn:ietf:params:oauth:token-type:access_token", "remediation-api",
                "remediation-mcp-server", KeycloakContainers.CLIENT_SECRET).accessToken();

        // Act + Assert
        client.post()
            .uri("/mcp")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + exchanged)
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .contentType(MediaType.APPLICATION_JSON)
            .body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")
            .exchange()
            .expectStatus()
            .isUnauthorized();
    }

    @Test
    void should_answer_401_when_the_token_has_the_server_audience_but_comes_from_a_client_that_is_not_authorized()
            throws Exception {
        // Arrange: rogue-app's token DOES have remediation-mcp-server in its audience (audience mapper of the realm),
        // but its authorized party is rogue-app, which is not in remediation.idp.authorized-parties
        var rogue = keycloak.login("rogue-app", "alice", "alice");
        var claims = KeycloakClient.claims(rogue);
        assertThat(claims.getAudience()).as("the audience check alone would accept this token")
            .contains("remediation-mcp-server");
        assertThat(claims.getStringClaim("azp")).isEqualTo("rogue-app");

        // Act + Assert
        client.post()
            .uri("/mcp")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + rogue)
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .contentType(MediaType.APPLICATION_JSON)
            .body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")
            .exchange()
            .expectStatus()
            .isUnauthorized();
        assertThatThrownBy(() -> callWith(rogue)).isInstanceOf(RuntimeException.class);
        target.verify(0, anyRequestedFor(anyUrl()));
    }
}
