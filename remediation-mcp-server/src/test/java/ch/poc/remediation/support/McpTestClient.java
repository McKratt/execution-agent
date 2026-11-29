package ch.poc.remediation.support;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A real MCP client (the SDK's, Streamable HTTP) that puts {@code Authorization: Bearer <token>} on every request,
 * like any MCP host does. The token comes from a supplier so that a test can change the user of a live session.
 */
public final class McpTestClient implements AutoCloseable {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** What a tool answered. */
    public record Reply(boolean error, String text, @Nullable JsonNode json) {

        public String outcome() {
            return json == null ? null : json.path("outcome").asString();
        }

        public String message() {
            return json == null ? null : json.path("message").asString();
        }

        public String state() {
            return json == null || json.path("state").isNull() ? null : json.path("state").asString();
        }

        public Integer replicas() {
            return json == null || json.path("replicas").isNull() ? null : json.path("replicas").asInt();
        }
    }

    private final McpSyncClient client;
    private final AtomicInteger initializeRequests;

    private McpTestClient(McpSyncClient client, AtomicInteger initializeRequests) {
        this.client = client;
        this.initializeRequests = initializeRequests;
    }

    /** How many {@code initialize} requests this client sent: more than one means the session was not reused. */
    public int initializeRequests() {
        return initializeRequests.get();
    }

    public static McpTestClient connect(int port, Supplier<String> token) {
        var initializeRequests = new AtomicInteger();
        var transport = HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
            .endpoint("/mcp")
            .httpRequestCustomizer((builder, method, uri, body, context) -> {
                if (body != null && body.contains("\"method\":\"initialize\"")) {
                    initializeRequests.incrementAndGet();
                }
                var current = token.get();
                if (current != null) {
                    builder.header("Authorization", "Bearer " + current);
                }
            })
            .build();
        var client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(15)).build();
        client.initialize();
        return new McpTestClient(client, initializeRequests);
    }

    public static McpTestClient connect(int port, String token) {
        return connect(port, () -> token);
    }

    public McpSchema.ListToolsResult listTools() {
        return client.listTools();
    }

    public Reply call(String tool, Map<String, Object> arguments) {
        CallToolResult result = client.callTool(McpSchema.CallToolRequest.builder(tool).arguments(arguments).build());
        var text = result.content().stream()
            .filter(TextContent.class::isInstance)
            .map(content -> ((TextContent) content).text())
            .findFirst()
            .orElse("");
        JsonNode json = null;
        try {
            json = JSON.readTree(text);
        }
        catch (RuntimeException notJson) {
            // the text of a framework error is not JSON
        }
        return new Reply(Boolean.TRUE.equals(result.isError()), text, json);
    }

    public McpSyncClient sdk() {
        return client;
    }

    @Override
    public void close() {
        client.close();
    }
}
