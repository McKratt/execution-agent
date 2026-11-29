package ch.poc.remediation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.poc.remediation.support.AbstractToolFlowIT;
import ch.poc.remediation.support.IntegrationTest;
import ch.poc.remediation.support.McpTestClient;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Stream;
import ch.poc.remediation.support.TestTokens;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcModernServerTransport;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStreamableServerTransportProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * The fallback: {@code REMEDIATION_MCP_PROTOCOL=STREAMABLE} (set here as that very placeholder, not as the Spring
 * property) makes the server speak the previous protocol (revision 2025-11-25, with a session) for a host that does
 * not speak MODERN. Only the essential subset is replayed here; the rest is proven on the default protocol.
 */
@IntegrationTest
@TestPropertySource(properties = "REMEDIATION_MCP_PROTOCOL=STREAMABLE")
class StreamableFallbackIT extends AbstractToolFlowIT {

    private static final String INITIALIZE = """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25",\
            "capabilities":{},"clientInfo":{"name":"it","version":"1"}}}""";

    @Autowired
    ApplicationContext context;

    @Autowired
    RestTestClient client;

    private int statusWithBearer(String token) {
        return client.post().uri("/mcp")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .contentType(MediaType.APPLICATION_JSON)
            .body(INITIALIZE)
            .exchange().returnResult().getStatus().value();
    }

    static Stream<Arguments> rejectedTokens() {
        return Stream.of(
                Arguments.of("audience is the target API", (Function<TestTokens, String>) t -> t.downstream("alice")),
                Arguments.of("authorized party is not allowed", (Function<TestTokens, String>) t -> t.with("alice",
                        "operator", c -> c.claim("azp", "other-app"))),
                Arguments.of("exp is missing", (Function<TestTokens, String>) t -> t.with("alice", "operator",
                        c -> c.expirationTime(null))),
                Arguments.of("algorithm is HS256", (Function<TestTokens, String>) t -> t
                    .hs256(t.validClaims("alice", "operator").build())));
    }

    @Test
    void should_speak_the_streamable_protocol_when_the_environment_variable_selects_it() {
        assertThat(context.getBeansOfType(WebMvcStreamableServerTransportProvider.class)).hasSize(1);
        assertThat(context.getBeansOfType(WebMvcModernServerTransport.class)).isEmpty();
        assertThat(context.getEnvironment().getProperty("spring.ai.mcp.server.protocol")).isEqualTo("STREAMABLE");
    }

    @Test
    void should_answer_401_with_the_resource_metadata_when_there_is_no_token() {
        client.post().uri("/mcp")
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .contentType(MediaType.APPLICATION_JSON)
            .body(INITIALIZE)
            .exchange()
            .expectStatus().isUnauthorized()
            .expectHeader().value(HttpHeaders.WWW_AUTHENTICATE, header -> assertThat(header)
                .contains("resource_metadata=\"http://localhost:"));
    }

    @Test
    void should_accept_the_valid_token_and_refuse_the_others_when_the_protocol_is_streamable() {
        assertThat(statusWithBearer(tokens.valid("alice", "operator"))).isEqualTo(200);
    }

    @ParameterizedTest(name = "401 when the {0}")
    @MethodSource("rejectedTokens")
    void should_answer_401_when_the_token_is_not_acceptable(String reason, Function<TestTokens, String> token) {
        assertThat(statusWithBearer(token.apply(tokens))).as(reason).isEqualTo(401);
    }

    @Test
    void should_run_a_tool_and_deny_bob_when_the_protocol_is_streamable() {
        try (var operator = McpTestClient.connectStreamable(port, operatorToken());
                var viewer = McpTestClient.connectStreamable(port, viewerToken())) {
            assertThat(operator.call("get_service_status", Map.of("service", "shop-api")).outcome()).isEqualTo("DONE");
            assertThat(operator.call("restart_service", Map.of("service", "shop-api")).outcome())
                .isEqualTo("DRY_RUN");
            assertThat(viewer.call("restart_service", Map.of("service", "shop-api")).outcome()).isEqualTo("DENIED");
        }
        assertThat(targetRequests()).hasSize(1);
        assertThat(targetRequests().getFirst().getHeader("Authorization")).isEqualTo("Bearer " + downstreamToken);
    }

    @Test
    void should_give_the_rights_of_the_current_token_when_a_session_is_reused_by_another_user() {
        // Arrange: ONE session, the token changes between calls
        var operator = operatorToken();
        var viewer = viewerToken();
        var current = new AtomicReference<>(operator);
        try (var client = McpTestClient.connectStreamable(port, current::get)) {
            // Act + Assert
            assertThat(client.call("restart_service", Map.of("service", "shop-api")).outcome()).isEqualTo("DRY_RUN");
            current.set(viewer);
            assertThat(client.call("restart_service", Map.of("service", "billing-api")).outcome()).isEqualTo("DENIED");
            current.set(operator);
            assertThat(client.call("clear_service_cache", Map.of("service", "billing-api")).outcome())
                .isEqualTo("DRY_RUN");
            // the same MCP session served the three calls: the client initialized once and never reconnected
            assertThat(client.initializeRequests()).as("initialize requests of the one session").isEqualTo(1);
        }
    }

    @Test
    void should_refuse_a_modern_client_when_the_server_runs_the_fallback_protocol() {
        // The symmetric limit: a host that speaks only MODERN cannot use the fallback.
        var token = operatorToken();
        assertThatThrownBy(() -> McpTestClient.connect(port, token).call("get_service_status",
                Map.of("service", "shop-api"))).isInstanceOf(RuntimeException.class);
        assertThat(List.copyOf(targetRequests())).isEmpty();
    }
}
