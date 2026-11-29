package ch.poc.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import ch.poc.remediation.support.AbstractToolFlowIT;
import ch.poc.remediation.support.IntegrationTest;
import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.modern.client.transport.McpHttpRequestCustomizer;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.mcp.modern.client.McpModernConnectionInfo;
import org.springframework.ai.mcp.modern.client.SyncModernMcpConnection;
import org.springframework.ai.mcp.modern.client.SyncModernMcpToolCallbackProvider;
import org.springframework.ai.mcp.ToolContextToMcpMetaConverter;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;

/**
 * "Reference host": what a backend (BFF) of the front-end application does when it has its own MCP client. A
 * simulated model decides to call a tool; the MODERN MCP client of Spring AI 2.1.0 (classes
 * {@code SyncModernMcpToolCallbackProvider} and {@code SyncModernMcpToolCallback}, on the SDK's modern client, so
 * revision 2026-07-28) sends the call with the Bearer token of
 * the user taken from the user's session context, not from the conversation. The test proves that the JWT is in the
 * HTTP header only: not in the prompt, not in the tool call chosen by the model, not in the body of the MCP request
 * (so not in {@code _meta}), not in what the tool answers.
 */
@IntegrationTest
class ReferenceHostIT extends AbstractToolFlowIT {

    /** Stand-in for the session of the logged-in user of the host application. */
    private static final ThreadLocal<String> USER_TOKEN = new ThreadLocal<>();

    /** A model that asks for one tool call, then answers, executing the tool like real chat models do. */
    private static final class ScriptedChatModel implements ChatModel {

        private final ToolCallingManager toolCallingManager = DefaultToolCallingManager.builder().build();
        final List<Prompt> prompts = new ArrayList<>();

        @Override
        public ChatResponse call(Prompt prompt) {
            prompts.add(prompt);
            boolean toolAlreadyRan = prompt.getInstructions().stream().anyMatch(ToolResponseMessage.class::isInstance);
            if (toolAlreadyRan) {
                return new ChatResponse(List.of(new Generation(new AssistantMessage("The restart was requested."))));
            }
            var toolCall = new AssistantMessage.ToolCall("call-1", "function", "restart_service",
                    "{\"service\":\"shop-api\"}");
            var request = new ChatResponse(
                    List.of(new Generation(AssistantMessage.builder().toolCalls(List.of(toolCall)).build())));
            var executed = toolCallingManager.executeToolCalls(prompt, request);
            return call(new Prompt(executed.conversationHistory(), prompt.getOptions()));
        }
    }

    /** The modern client of a host: the token comes from the user's session (a ThreadLocal), never from the model. */
    private McpSyncClient hostClient(List<String> requestBodies, java.util.function.Supplier<String> fixedToken) {
        var transport = HttpClientMcpTransport.builder("http://localhost:" + port + "/mcp")
            .requestCustomizer(McpHttpRequestCustomizer.fromSync((request, headers, context) -> {
                requestBodies.add(request.body());
                // The context is the one that the client's transportContextProvider gave on the CALLING thread: the
                // customizer itself runs on another thread and cannot read the ThreadLocal.
                Object token = context.get("user-token");
                if (token == null && fixedToken != null) {
                    token = fixedToken.get();
                }
                if (token != null) {
                    headers.set("Authorization", "Bearer " + token);
                }
            }))
            .build();
        return McpClient.sync(transport)
            .transportContextProvider(() -> USER_TOKEN.get() == null ? McpTransportContext.EMPTY
                    : McpTransportContext.create(Map.of("user-token", USER_TOKEN.get())))
            .build();
    }

    private static SyncModernMcpToolCallbackProvider provider(McpSyncClient client,
            ToolContextToMcpMetaConverter converter) {
        var info = new McpModernConnectionInfo("remediation",
                new Implementation("reference-host", null, "1", null, null, null));
        return SyncModernMcpToolCallbackProvider.builder()
            .connection(SyncModernMcpConnection.shared(info, client))
            .toolContextToMcpMetaConverter(converter)
            // the model sees the tool names of the server as they are (no "remediation_" prefix)
            .toolNamePrefixGenerator((connectionInfo, tool) -> tool.name())
            .build();
    }

    private static List<String> toolResponses(ScriptedChatModel model) {
        return model.prompts.getLast()
            .getInstructions()
            .stream()
            .filter(ToolResponseMessage.class::isInstance)
            .map(ToolResponseMessage.class::cast)
            .flatMap(message -> message.getResponses().stream())
            .map(ToolResponseMessage.ToolResponse::responseData)
            .toList();
    }

    @Test
    void should_carry_the_user_token_in_the_header_only_when_the_model_decides_to_call_a_tool() {
        // Arrange
        var userToken = operatorToken();
        var requestBodies = new CopyOnWriteArrayList<String>();
        var model = new ScriptedChatModel();
        USER_TOKEN.set(userToken);
        try {
            var mcpClient = hostClient(requestBodies, null);
            var provider = provider(mcpClient, ToolContextToMcpMetaConverter.noOp());
            var options = ToolCallingChatOptions.builder()
                .toolCallbacks(provider.getToolCallbacks())
                .toolContext(Map.of("tenant", "acme"))
                .build();

            // Act
            var answer = model.call(new Prompt(List.<Message>of(new UserMessage("Please restart shop-api")), options));

            // Assert: the tool ran for the user (dry-run answer), through the real server, on the MODERN protocol
            assertThat(toolResponses(model)).hasSize(1);
            assertThat(toolResponses(model).getFirst()).contains("DRY_RUN");
            assertThat(answer.getResult().getOutput().getText()).isEqualTo("The restart was requested.");
            assertThat(requestBodies).anyMatch(body -> body.contains("\"method\":\"tools/call\""))
                .noneMatch(body -> body.contains("\"method\":\"initialize\""));
        }
        finally {
            USER_TOKEN.remove();
        }

        // ... the token is nowhere the model could see it, nor in the MCP requests (so not in _meta)
        for (var request : requestBodies) {
            assertThat(request).as("body of an MCP request").doesNotContain(userToken);
        }
        assertThat(requestBodies).noneMatch(body -> body.contains("tenant"));
        assertThat(model.prompts.stream().flatMap(prompt -> prompt.getInstructions().stream()).map(Object::toString))
            .noneMatch(text -> text.contains(userToken) || text.contains("eyJ"));
        // ... the server did exchange the token for its own backend call (dry-run: no call to the target itself)
        assertThat(targetRequests()).isEmpty();
        assertThat(tokenRequests()).hasSize(1);
        assertThat(tokenRequests().getFirst().getBodyAsString()).contains("subject_token=");
    }

    @Test
    void should_show_what_the_no_op_converter_prevents_when_the_default_converter_sends_the_tool_context() {
        // Arrange: a negative control. With Spring AI's DEFAULT converter, everything in the ToolContext goes to the
        // _meta of the MCP request; with noOp() (used above) nothing does.
        var userToken = operatorToken();
        var requestBodies = new CopyOnWriteArrayList<String>();
        var model = new ScriptedChatModel();
        USER_TOKEN.set(userToken);
        try {
            var provider = provider(hostClient(requestBodies, null), ToolContextToMcpMetaConverter.defaultConverter());
            var options = ToolCallingChatOptions.builder()
                .toolCallbacks(provider.getToolCallbacks())
                .toolContext(Map.of("tenant", "acme"))
                .build();

            // Act
            model.call(new Prompt(List.<Message>of(new UserMessage("Please restart shop-api")), options));
        }
        finally {
            USER_TOKEN.remove();
        }

        // Assert
        assertThat(requestBodies).anyMatch(body -> body.contains("tenant") && body.contains("acme"));
    }

    @Test
    void should_prove_that_the_prompt_never_contains_the_token_when_the_conversation_is_recorded() {
        // Arrange
        var userToken = operatorToken();
        var model = new ScriptedChatModel();
        var requestBodies = new CopyOnWriteArrayList<String>();
        var provider = provider(hostClient(requestBodies, () -> userToken), ToolContextToMcpMetaConverter.noOp());
        var options = ToolCallingChatOptions.builder().toolCallbacks(provider.getToolCallbacks()).build();

        // Act
        model.call(new Prompt(List.<Message>of(new UserMessage("Please restart shop-api")), options));

        // Assert: every message of every prompt sent to the model, tool results included
        assertThat(model.prompts).isNotEmpty();
        assertThat(model.prompts.stream().flatMap(prompt -> prompt.getInstructions().stream()).map(Object::toString))
            .noneMatch(text -> text.contains(userToken) || text.contains(downstreamToken) || text.contains("eyJ"));
        assertThat(requestBodies).noneMatch(body -> body.contains(userToken));
    }
}
