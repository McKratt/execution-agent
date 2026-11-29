package ch.poc.remediation.support;

import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.modern.client.transport.McpHttpRequestCustomizer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A real MCP client of the SDK that puts {@code Authorization: Bearer <token>} on every request, like any MCP host
 * does. The default is the MODERN protocol (revision 2026-07-28, no {@code initialize}, no session), which is the
 * default of the server; {@link #connectStreamable} speaks the STREAMABLE fallback (2025-11-25, with a session).
 * The token comes from a supplier so that a test can change the user of a live connection.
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

    /** A tool as listed by the server, whatever the protocol. */
    public record ToolInfo(String name, Boolean readOnlyHint, Boolean destructiveHint, Boolean idempotentHint,
            Boolean openWorldHint, String inputSchema) {
    }

    /** The two protocols, behind one small interface. */
    private interface Backend extends AutoCloseable {

        List<ToolInfo> listTools();

        Reply call(String tool, Map<String, Object> arguments);

        @Override
        void close();
    }

    private final Backend backend;
    private final AtomicInteger initializeRequests;
    private final boolean modern;

    private McpTestClient(Backend backend, AtomicInteger initializeRequests, boolean modern) {
        this.backend = backend;
        this.initializeRequests = initializeRequests;
        this.modern = modern;
    }

    /** MODERN client (the default of the server). */
    public static McpTestClient connect(int port, Supplier<String> token) {
        var initializeRequests = new AtomicInteger();
        var transport = HttpClientMcpTransport.builder("http://localhost:" + port + "/mcp")
            .requestCustomizer(McpHttpRequestCustomizer.fromSync((request, headers, context) -> {
                if ("initialize".equals(request.mcpMethod())) {
                    initializeRequests.incrementAndGet();
                }
                var current = token.get();
                if (current != null) {
                    headers.set("Authorization", "Bearer " + current);
                }
            }))
            .build();
        var client = io.modelcontextprotocol.modern.client.McpClient.sync(transport)
            .roundTimeout(Duration.ofSeconds(15))
            .build();
        return new McpTestClient(new ModernBackend(client), initializeRequests, true);
    }

    public static McpTestClient connect(int port, String token) {
        return connect(port, () -> token);
    }

    /** STREAMABLE client (the fallback): initializes a session first. */
    public static McpTestClient connectStreamable(int port, Supplier<String> token) {
        var initializeRequests = new AtomicInteger();
        var transport = io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport
            .builder("http://localhost:" + port)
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
        var client = io.modelcontextprotocol.client.McpClient.sync(transport)
            .requestTimeout(Duration.ofSeconds(15))
            .build();
        client.initialize();
        return new McpTestClient(new StreamableBackend(client), initializeRequests, false);
    }

    public static McpTestClient connectStreamable(int port, String token) {
        return connectStreamable(port, () -> token);
    }

    public boolean isModern() {
        return modern;
    }

    /** How many {@code initialize} requests this client sent: none in MODERN, one per session in STREAMABLE. */
    public int initializeRequests() {
        return initializeRequests.get();
    }

    public List<ToolInfo> listTools() {
        return backend.listTools();
    }

    public Reply call(String tool, Map<String, Object> arguments) {
        return backend.call(tool, arguments);
    }

    /** The SDK client of the MODERN protocol (for tests that need the protocol's own calls, such as discover). */
    public io.modelcontextprotocol.modern.client.McpSyncClient modernSdk() {
        return ((ModernBackend) backend).client;
    }

    @Override
    public void close() {
        backend.close();
    }

    private static Reply reply(boolean error, String text) {
        JsonNode json = null;
        try {
            json = JSON.readTree(text);
        }
        catch (RuntimeException notJson) {
            // the text of a framework error is not JSON
        }
        return new Reply(error, text, json);
    }

    private static final class ModernBackend implements Backend {

        private final io.modelcontextprotocol.modern.client.McpSyncClient client;

        ModernBackend(io.modelcontextprotocol.modern.client.McpSyncClient client) {
            this.client = client;
        }

        @Override
        public List<ToolInfo> listTools() {
            return client.tools().list().tools().stream()
                .map(tool -> new ToolInfo(tool.name(), tool.annotations().readOnlyHint(),
                        tool.annotations().destructiveHint(), tool.annotations().idempotentHint(),
                        tool.annotations().openWorldHint(), String.valueOf(tool.inputSchema())))
                .toList();
        }

        @Override
        public Reply call(String tool, Map<String, Object> arguments) {
            var result = client.tool(tool).arguments(arguments).call();
            var text = result.content().stream()
                .filter(io.modelcontextprotocol.modern.McpSchema.TextContent.class::isInstance)
                .map(content -> ((io.modelcontextprotocol.modern.McpSchema.TextContent) content).text())
                .findFirst()
                .orElse("");
            return reply(Boolean.TRUE.equals(result.isError()), text);
        }

        @Override
        public void close() {
            // MODERN has no session to close: the client only holds an HTTP client
        }
    }

    private static final class StreamableBackend implements Backend {

        private final io.modelcontextprotocol.client.McpSyncClient client;

        StreamableBackend(io.modelcontextprotocol.client.McpSyncClient client) {
            this.client = client;
        }

        @Override
        public List<ToolInfo> listTools() {
            return client.listTools().tools().stream()
                .map(tool -> new ToolInfo(tool.name(), tool.annotations().readOnlyHint(),
                        tool.annotations().destructiveHint(), tool.annotations().idempotentHint(),
                        tool.annotations().openWorldHint(), String.valueOf(tool.inputSchema())))
                .toList();
        }

        @Override
        public Reply call(String tool, Map<String, Object> arguments) {
            var result = client.callTool(
                    io.modelcontextprotocol.spec.McpSchema.CallToolRequest.builder(tool).arguments(arguments).build());
            var text = result.content().stream()
                .filter(io.modelcontextprotocol.spec.McpSchema.TextContent.class::isInstance)
                .map(content -> ((io.modelcontextprotocol.spec.McpSchema.TextContent) content).text())
                .findFirst()
                .orElse("");
            return reply(Boolean.TRUE.equals(result.isError()), text);
        }

        @Override
        public void close() {
            client.close();
        }
    }
}
