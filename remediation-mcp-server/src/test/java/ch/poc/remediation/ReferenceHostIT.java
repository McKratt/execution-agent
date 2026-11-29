package ch.poc.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import ch.poc.remediation.support.AbstractToolFlowIT;
import ch.poc.remediation.support.IntegrationTest;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.common.McpTransportContext;
import java.time.Duration;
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
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.mcp.ToolContextToMcpMetaConverter;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;

/**
 * "Reference host": what a backend (BFF) of the front-end application does when it has its own MCP client. A
 * simulated model decides to call a tool; a real MCP client (Streamable HTTP) sends the call with the Bearer token of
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

    @Test
    void should_carry_the_user_token_in_the_header_only_when_the_model_decides_to_call_a_tool() {
        // Arrange
        var userToken = operatorToken();
        var requestBodies = new CopyOnWriteArrayList<String>();
        var transport = HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
            .endpoint("/mcp")
            .httpRequestCustomizer((builder, method, uri, body, context) -> {
                requestBodies.add(body == null ? "" : body);
                // The closing of the MCP session (a DELETE) is not made on the calling thread, so the context provider
                // is not consulted: this host falls back to the token of the session it is closing, otherwise the
                // session would stay open on the server and delay its graceful shutdown.
                var token = context.get("user-token") != null ? context.get("user-token") : userToken;
                if (token != null) {
                    builder.header("Authorization", "Bearer " + token);
                }
            })
            .build();
        // The user's session is on this thread for the whole conversation, including the closing of the MCP session
        // (the DELETE of the session is authenticated like any other request).
        USER_TOKEN.set(userToken);
        try (var mcpClient = McpClient.sync(transport)
            .requestTimeout(Duration.ofSeconds(15))
            // read on the calling thread, before each call: the token never goes through the model
            .transportContextProvider(() -> USER_TOKEN.get() == null ? McpTransportContext.EMPTY
                    : McpTransportContext.create(Map.of("user-token", USER_TOKEN.get())))
            .build()) {
            var provider = SyncMcpToolCallbackProvider.builder()
                .mcpClients(mcpClient)
                // the tool context must never become "_meta" of the MCP request
                .toolContextToMcpMetaConverter(ToolContextToMcpMetaConverter.noOp())
                .build();
            var model = new ScriptedChatModel();

            // Act
            ChatResponse answer;
            {
                mcpClient.initialize();
                var options = ToolCallingChatOptions.builder()
                    .toolCallbacks(provider.getToolCallbacks())
                    .toolContext(Map.of("tenant", "acme"))
                    .build();
                answer = model.call(new Prompt(List.<Message>of(new UserMessage("Please restart shop-api")), options));
            }

            // Assert: the tool ran for the user (dry-run answer), through the real server
            var toolResponses = model.prompts.getLast()
                .getInstructions()
                .stream()
                .filter(ToolResponseMessage.class::isInstance)
                .map(ToolResponseMessage.class::cast)
                .flatMap(message -> message.getResponses().stream())
                .toList();
            assertThat(toolResponses).hasSize(1);
            assertThat(toolResponses.getFirst().responseData()).contains("DRY_RUN");
            assertThat(answer.getResult().getOutput().getText()).isEqualTo("The restart was requested.");
        }
        finally {
            USER_TOKEN.remove();
        }

        // ... the token is nowhere the model could see it
        for (var request : requestBodies) {
            assertThat(request).as("body of an MCP request").doesNotContain(userToken);
        }
        assertThat(requestBodies).anyMatch(body -> body.contains("tools/call"));
        assertThat(requestBodies).noneMatch(body -> body.contains("tenant"));
        // ... the server did exchange the token for its own backend call (dry-run: no call to the target itself)
        assertThat(targetRequests()).isEmpty();
        assertThat(tokenRequests()).hasSize(1);
        assertThat(tokenRequests().getFirst().getBodyAsString()).contains("subject_token=");
    }

    @Test
    void should_prove_that_the_prompt_never_contains_the_token_when_the_conversation_is_recorded() {
        // Arrange
        var userToken = operatorToken();
        var model = new ScriptedChatModel();
        var transport = HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
            .endpoint("/mcp")
            .httpRequestCustomizer((builder, method, uri, body, context) -> builder.header("Authorization",
                    "Bearer " + userToken))
            .build();
        try (var mcpClient = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(15)).build()) {
            mcpClient.initialize();
            var provider = SyncMcpToolCallbackProvider.builder().mcpClients(mcpClient).build();
            var options = ToolCallingChatOptions.builder()
                .toolCallbacks(provider.getToolCallbacks())
                .build();

            // Act
            model.call(new Prompt(List.<Message>of(new UserMessage("Please restart shop-api")), options));
        }

        // Assert: every message of every prompt sent to the model, tool results included
        assertThat(model.prompts).isNotEmpty();
        assertThat(model.prompts.stream().flatMap(prompt -> prompt.getInstructions().stream()).map(Object::toString))
            .noneMatch(text -> text.contains(userToken) || text.contains(downstreamToken) || text.contains("eyJ"));
    }
}
