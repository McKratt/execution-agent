package ch.poc.remediation;

import ch.poc.remediation.support.AbstractToolFlowIT;
import ch.poc.remediation.support.IntegrationTest;
import ch.poc.remediation.support.WireCapture;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

@IntegrationTest
@Import(WireCapture.class)
class ModernProtocolIT extends AbstractToolFlowIT {

    @Autowired
    RestTestClient client;

    void post(String token, String version, String method, String name, String body) {
        var spec = client.post().uri("/mcp").header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .contentType(MediaType.APPLICATION_JSON);
        if (token != null) spec = spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        if (version != null) spec = spec.header("MCP-Protocol-Version", version);
        if (method != null) spec = spec.header("Mcp-Method", method);
        if (name != null) spec = spec.header("Mcp-Name", name);
        spec.body(body).exchange().returnResult();
    }

    static final String META = "\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\",\"io.modelcontextprotocol/clientCapabilities\":{}}";

    @Test
    void explore() throws Exception {
        WireCapture.clear();
        var t = operatorToken();
        // no token
        post(null, "2026-07-28", "server/discover", null, "{\"jsonrpc\":\"2.0\",\"method\":\"server/discover\",\"id\":1,\"params\":{" + META + "}}");
        // legacy initialize
        post(t, null, null, null, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-11-25\",\"capabilities\":{},\"clientInfo\":{\"name\":\"x\",\"version\":\"1\"}}}");
        // legacy initialize with header
        post(t, "2025-11-25", "initialize", null, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-11-25\",\"capabilities\":{},\"clientInfo\":{\"name\":\"x\",\"version\":\"1\"}}}");
        // unsupported version
        post(t, "1900-01-01", "server/discover", null, "{\"jsonrpc\":\"2.0\",\"method\":\"server/discover\",\"id\":1,\"params\":{\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"1900-01-01\",\"io.modelcontextprotocol/clientCapabilities\":{}}}}");
        // missing version header
        post(t, null, "server/discover", null, "{\"jsonrpc\":\"2.0\",\"method\":\"server/discover\",\"id\":1,\"params\":{" + META + "}}");
        // missing _meta
        post(t, "2026-07-28", "server/discover", null, "{\"jsonrpc\":\"2.0\",\"method\":\"server/discover\",\"id\":1}");
        // header mismatch
        post(t, "2026-07-28", "tools/list", null, "{\"jsonrpc\":\"2.0\",\"method\":\"server/discover\",\"id\":1,\"params\":{" + META + "}}");
        // tools/call without Mcp-Name
        post(t, "2026-07-28", "tools/call", null, "{\"jsonrpc\":\"2.0\",\"method\":\"tools/call\",\"id\":1,\"params\":{\"name\":\"get_service_status\",\"arguments\":{\"service\":\"shop-api\"}," + META + "}}");
        // unknown method
        post(t, "2026-07-28", "nope/nope", null, "{\"jsonrpc\":\"2.0\",\"method\":\"nope/nope\",\"id\":1,\"params\":{" + META + "}}");
        // big body
        post(t, "2026-07-28", "server/discover", null, "{\"jsonrpc\":\"2.0\",\"method\":\"server/discover\",\"id\":1,\"params\":{" + META + ",\"pad\":\"" + "x".repeat(70000) + "\"}}");
        Files.writeString(Path.of("target/modern-wire-errors.txt"), String.join("\n-----\n", WireCapture.exchanges()));
    }
}
