package ch.poc.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import ch.poc.remediation.support.AbstractToolFlowIT;
import ch.poc.remediation.support.IntegrationTest;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.modern.client.transport.McpHttpRequestCustomizer;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * The same checks with {@code spring.ai.mcp.server.protocol=MODERN} (MCP revision 2026-07-28: no
 * {@code initialize}, no session). The default of the server stays STREAMABLE; this class only records what has been
 * proven for MODERN, with the fake identity provider (not the real Keycloak).
 */
@IntegrationTest
@TestPropertySource(properties = "spring.ai.mcp.server.protocol=MODERN")
class ModernProtocolIT extends AbstractToolFlowIT {

    @Autowired
    RestTestClient client;

    private HttpClientMcpTransport transportWith(String token) {
        return HttpClientMcpTransport.builder("http://localhost:" + port + "/mcp")
            .requestCustomizer(McpHttpRequestCustomizer.fromSync(
                    (request, headers, context) -> headers.set("Authorization", "Bearer " + token)))
            .build();
    }

    private static String text(io.modelcontextprotocol.modern.McpSchema.CallToolResult result) {
        return result.content().stream().filter(TextContent.class::isInstance).map(c -> ((TextContent) c).text())
            .findFirst().orElse("");
    }

    @Test
    void should_answer_401_with_the_resource_metadata_when_there_is_no_token() {
        client.post()
            .uri("/mcp")
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .contentType(MediaType.APPLICATION_JSON)
            .body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")
            .exchange()
            .expectStatus()
            .isUnauthorized()
            .expectHeader()
            .value(HttpHeaders.WWW_AUTHENTICATE, header -> assertThat(header).contains("resource_metadata="));
    }

    @Test
    void should_answer_401_when_the_audience_is_wrong() {
        // Arrange
        var wrongAudience = tokens.with("alice", "operator", claims -> claims.audience(List.of("remediation-api")));

        // Act + Assert
        client.post()
            .uri("/mcp")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongAudience)
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .contentType(MediaType.APPLICATION_JSON)
            .body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")
            .exchange()
            .expectStatus()
            .isUnauthorized();
    }

    @Test
    void should_run_a_tool_for_the_user_and_deny_a_viewer_when_the_protocol_is_modern() {
        // Arrange
        var operator = McpClient.sync(transportWith(operatorToken())).build();
        var viewer = McpClient.sync(transportWith(viewerToken())).build();

        // Act
        var status = operator.tool("get_service_status").arguments(Map.of("service", "shop-api")).call();
        var restart = operator.tool("restart_service").arguments(Map.of("service", "shop-api")).call();
        var denied = viewer.tool("restart_service").arguments(Map.of("service", "shop-api")).call();

        // Assert
        assertThat(text(status)).contains("\"outcome\":\"DONE\"").contains("\"state\":\"DEGRADED\"");
        assertThat(text(restart)).contains("\"outcome\":\"DRY_RUN\"");
        assertThat(text(denied)).contains("\"outcome\":\"DENIED\"");
        assertThat(targetRequests()).hasSize(1);
        assertThat(targetRequests().getFirst().getHeader("Authorization")).isEqualTo("Bearer " + downstreamToken);
    }
}
