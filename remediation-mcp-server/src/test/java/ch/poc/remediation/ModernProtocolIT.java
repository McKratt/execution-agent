package ch.poc.remediation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.poc.remediation.support.AbstractToolFlowIT;
import ch.poc.remediation.support.IntegrationTest;
import ch.poc.remediation.support.McpTestClient;
import ch.poc.remediation.support.WireCapture;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcModernServerTransport;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStreamableServerTransportProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * The protocol of the server, with NO test property: the default, from application.yaml. It is MODERN, that is MCP
 * revision 2026-07-28 (Spring AI {@code protocol: MODERN}): no {@code initialize}, no session, every message is its own
 * POST that carries the protocol version in {@code _meta} and in the {@code MCP-Protocol-Version} header.
 * The 400-class answers below are the contract that a client in another language must follow; the wire of a real
 * exchange is written to {@code target/modern-wire.txt}.
 */
@IntegrationTest
@Import(WireCapture.class)
class ModernProtocolIT extends AbstractToolFlowIT {

    /** {@code LATEST_PROTOCOL_VERSION} of schema/2026-07-28/schema.ts in the MCP specification repository. */
    private static final String REVISION = "2026-07-28";

    private static final String META = "\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"" + REVISION
            + "\",\"io.modelcontextprotocol/clientCapabilities\":{}}";

    private static final String DISCOVER = "{\"jsonrpc\":\"2.0\",\"method\":\"server/discover\",\"id\":1,\"params\":{"
            + META + "}}";

    @Autowired
    ApplicationContext context;

    @Autowired
    RestTestClient client;

    private RestTestClient.RequestBodySpec raw(String token, String version, String method) {
        var spec = client.post()
            .uri("/mcp")
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .contentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            spec = spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        if (version != null) {
            spec = spec.header("MCP-Protocol-Version", version);
        }
        if (method != null) {
            spec = spec.header("Mcp-Method", method);
        }
        return spec;
    }

    @Test
    void should_run_the_modern_protocol_when_nothing_selects_another_one() {
        assertThat(context.getBeansOfType(WebMvcModernServerTransport.class)).hasSize(1);
        assertThat(context.getBeansOfType(WebMvcStreamableServerTransportProvider.class)).isEmpty();
        assertThat(context.getEnvironment().getProperty("spring.ai.mcp.server.protocol")).isEqualTo("MODERN");
    }

    @Test
    void should_declare_the_2026_07_28_revision_when_a_client_asks_server_discover() {
        // Arrange
        try (var mcp = McpTestClient.connect(port, operatorToken())) {
            // Act
            var discovered = mcp.modernSdk().discover();

            // Assert: read from the real answer of the server
            assertThat(discovered.supportedVersions()).containsExactly(REVISION);
            assertThat(discovered.capabilities().tools()).isNotNull();
        }
    }

    @Test
    void should_answer_discover_with_the_revision_and_the_identity_of_the_server_when_the_token_is_valid() {
        raw(operatorToken(), REVISION, "server/discover").body(DISCOVER).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.result.supportedVersions[0]").isEqualTo(REVISION)
            .jsonPath("$.result.supportedVersions.length()").isEqualTo(1)
            .jsonPath("$.result._meta['io.modelcontextprotocol/serverInfo'].name").isEqualTo("remediation-mcp-server");
    }

    @Test
    void should_answer_401_to_server_discover_when_there_is_no_token() {
        raw(null, REVISION, "server/discover").body(DISCOVER).exchange()
            .expectStatus().isUnauthorized()
            .expectHeader()
            .value(HttpHeaders.WWW_AUTHENTICATE, header -> assertThat(header).contains("resource_metadata="));
    }

    @Test
    void should_never_give_a_session_id_and_never_initialize_when_a_client_works() {
        // Arrange
        WireCapture.clear();
        try (var mcp = McpTestClient.connect(port, operatorToken())) {
            // Act
            mcp.call("get_service_status", Map.of("service", "shop-api"));
            mcp.call("get_service_status", Map.of("service", "billing-api"));

            // Assert
            assertThat(mcp.initializeRequests()).isZero();
        }
        assertThat(WireCapture.exchanges()).isNotEmpty()
            .allSatisfy(wire -> assertThat(wire.toLowerCase()).doesNotContain("mcp-session-id")
                .doesNotContain("\"method\":\"initialize\""));
        raw(operatorToken(), REVISION, "tools/list")
            .body("{\"jsonrpc\":\"2.0\",\"method\":\"tools/list\",\"id\":2,\"params\":{" + META + "}}").exchange()
            .expectStatus().isOk()
            .expectHeader().doesNotExist("Mcp-Session-Id");
    }

    @Test
    void should_refuse_the_initialize_handshake_and_name_the_supported_revision_when_a_legacy_client_comes() {
        raw(operatorToken(), "2025-11-25", "initialize").body("""
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25",
                "capabilities":{},"clientInfo":{"name":"legacy","version":"1"}}}""").exchange()
            .expectStatus().isBadRequest()
            .expectBody()
            .jsonPath("$.error.code").isEqualTo(-32022)
            .jsonPath("$.error.data.supported[0]").isEqualTo(REVISION)
            .jsonPath("$.error.data.requested").isEqualTo("2025-11-25")
            .jsonPath("$.error.message").value(message -> assertThat((String) message)
                .contains("does not support the initialize handshake"));
    }

    @Test
    void should_refuse_a_client_of_the_previous_streamable_protocol_when_it_tries_to_initialize_a_session() {
        // A host that still speaks 2025-11-25 (the STREAMABLE client of the SDK) cannot use this server by default.
        var token = operatorToken();
        assertThatThrownBy(() -> McpTestClient.connectStreamable(port, token).close())
            .isInstanceOf(RuntimeException.class);
        assertThat(targetRequests()).isEmpty();
    }

    @Test
    void should_answer_400_with_a_closed_error_code_when_the_protocol_headers_or_meta_are_wrong() {
        var token = operatorToken();
        // unknown revision: -32022 UnsupportedProtocolVersion, with the supported list
        raw(token, "1900-01-01", "server/discover").body(DISCOVER.replace(REVISION, "1900-01-01")).exchange()
            .expectStatus().isBadRequest().expectBody()
            .jsonPath("$.error.code").isEqualTo(-32022).jsonPath("$.error.data.supported[0]").isEqualTo(REVISION);
        // header missing: -32020
        raw(token, null, "server/discover").body(DISCOVER).exchange().expectStatus().isBadRequest().expectBody()
            .jsonPath("$.error.code").isEqualTo(-32020);
        raw(token, REVISION, null).body(DISCOVER).exchange().expectStatus().isBadRequest().expectBody()
            .jsonPath("$.error.code").isEqualTo(-32020);
        // Mcp-Method that is not the method of the body: -32020
        raw(token, REVISION, "tools/list").body(DISCOVER).exchange().expectStatus().isBadRequest().expectBody()
            .jsonPath("$.error.code").isEqualTo(-32020);
        // tools/call without Mcp-Name: -32020
        raw(token, REVISION, "tools/call").body("{\"jsonrpc\":\"2.0\",\"method\":\"tools/call\",\"id\":1,\"params\":"
                + "{\"name\":\"get_service_status\",\"arguments\":{\"service\":\"shop-api\"}," + META + "}}")
            .exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.error.code").isEqualTo(-32020);
        // no params at all: -32602
        raw(token, REVISION, "server/discover").body("{\"jsonrpc\":\"2.0\",\"method\":\"server/discover\",\"id\":1}")
            .exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.error.code").isEqualTo(-32602);
        // unknown method: 404 -32601
        raw(token, REVISION, "nope/nope").body("{\"jsonrpc\":\"2.0\",\"method\":\"nope/nope\",\"id\":1,\"params\":{"
                + META + "}}").exchange().expectStatus().isNotFound().expectBody()
            .jsonPath("$.error.code").isEqualTo(-32601);
    }

    @Test
    void should_refuse_a_body_above_the_configured_size_when_a_request_is_too_big() {
        raw(operatorToken(), REVISION, "server/discover")
            .body("{\"jsonrpc\":\"2.0\",\"method\":\"server/discover\",\"id\":1,\"params\":{" + META + ",\"pad\":\""
                    + "x".repeat(70_000) + "\"}}")
            .exchange()
            .expectStatus().isEqualTo(413);
    }

    @Test
    void should_fail_the_call_of_the_modern_client_with_the_401_when_the_token_is_not_accepted() {
        // The modern client connects lazily (no initialize): the refusal comes with the first call.
        var wrongAudience = tokens.downstream("alice");
        assertThatThrownBy(() -> {
            try (var mcp = McpTestClient.connect(port, wrongAudience)) {
                mcp.call("get_service_status", Map.of("service", "shop-api"));
            }
        }).isInstanceOf(RuntimeException.class).hasMessageContaining("401");
        assertThat(targetRequests()).isEmpty();
        assertThat(tokenRequests()).isEmpty();
    }

    @Test
    void should_run_a_tool_for_the_user_and_deny_a_viewer_when_the_protocol_is_modern() {
        // Arrange
        try (var operator = McpTestClient.connect(port, operatorToken());
                var viewer = McpTestClient.connect(port, viewerToken())) {
            // Act
            var status = operator.call("get_service_status", Map.of("service", "shop-api"));
            var restart = operator.call("restart_service", Map.of("service", "shop-api"));
            var denied = viewer.call("restart_service", Map.of("service", "shop-api"));

            // Assert
            assertThat(status.outcome()).isEqualTo("DONE");
            assertThat(status.state()).isEqualTo("DEGRADED");
            assertThat(restart.outcome()).isEqualTo("DRY_RUN");
            assertThat(denied.outcome()).isEqualTo("DENIED");
        }
        assertThat(targetRequests()).hasSize(1);
        assertThat(targetRequests().getFirst().getHeader("Authorization")).isEqualTo("Bearer " + downstreamToken);
    }

    @Test
    void should_write_the_wire_of_a_real_modern_exchange_when_a_client_discovers_lists_and_calls() throws Exception {
        // Arrange
        WireCapture.clear();
        try (var mcp = McpTestClient.connect(port, operatorToken())) {
            // Act
            mcp.modernSdk().discover();
            mcp.listTools();
            mcp.call("restart_service", Map.of("service", "shop-api"));
            mcp.call("get_service_status", Map.of("service", "shop-api"));
        }

        // Assert: what a client in another language has to send
        var wires = List.copyOf(WireCapture.exchanges());
        Files.writeString(Path.of("target/modern-wire.txt"), String.join("\n-----\n", wires));
        assertThat(wires).hasSize(4);
        assertThat(wires.get(0)).contains("Mcp-Method: server/discover").contains("MCP-Protocol-Version: " + REVISION)
            .contains("Authorization: Bearer <redacted>");
        assertThat(wires.get(3)).contains("Mcp-Method: tools/call")
            .contains("Mcp-Name: get_service_status")
            .contains("\"io.modelcontextprotocol/protocolVersion\":\"" + REVISION + "\"")
            .contains("\"io.modelcontextprotocol/clientCapabilities\":{}")
            .contains("HTTP 200")
            .contains("Content-Type: application/json")
            .contains("\"resultType\":\"complete\"");
    }
}
