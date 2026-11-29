package ch.poc.agentmonitoring.adapter.out.ai;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.ai.bedrock.converse.BedrockChatOptions;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.metadata.FinishReasonCategory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;

import ch.poc.agentmonitoring.application.domain.model.Anomaly;
import ch.poc.agentmonitoring.application.domain.model.AnomalyType;
import ch.poc.agentmonitoring.application.domain.model.CheckPolicy;
import ch.poc.agentmonitoring.application.domain.model.ContentSource;
import ch.poc.agentmonitoring.application.domain.model.FetchResult;
import ch.poc.agentmonitoring.application.domain.model.Finding;
import ch.poc.agentmonitoring.application.domain.model.IncidentReport;
import ch.poc.agentmonitoring.application.domain.model.InvestigationStatus;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTarget;
import ch.poc.agentmonitoring.application.domain.model.Notification;
import ch.poc.agentmonitoring.application.domain.model.NotificationOutcome;
import ch.poc.agentmonitoring.application.domain.model.ProbeResult;
import ch.poc.agentmonitoring.application.domain.model.ScreeningResult;
import ch.poc.agentmonitoring.application.domain.model.Severity;
import ch.poc.agentmonitoring.application.port.out.ContentScreener;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests of {@link BedrockIncidentInvestigator} with a real {@link ChatClient} on a scripted
 * {@link ChatModel} stub (the tool-calling loop of Spring AI runs for real).
 */
class BedrockIncidentInvestigatorTest {

    private static final Instant NOW = Instant.parse("2026-11-28T10:15:30Z");

    private static final MonitoredTarget TARGET = new MonitoredTarget("shop", URI.create("http://localhost:8089"),
            List.of("/actuator/health"), List.of("/actuator/health", "/actuator/metrics"),
            new CheckPolicy(200, Duration.ofSeconds(2), null, true), List.of("user1@it.example.com"));

    private static final Anomaly ANOMALY = new Anomaly("shop", NOW,
            List.of(new Finding(AnomalyType.UNEXPECTED_STATUS, "/actuator/health", "expected status 200 but got 503")),
            List.of(new ProbeResult("shop", "/actuator/health", NOW, 503, Duration.ofMillis(80),
                    "{\"status\":\"DOWN\"}", null)));

    private static final String NOTIFY_ARGUMENTS = """
            {"targetName":"shop","severity":"HIGH","subject":"Shop unavailable",\
            "message":"The shop is currently unavailable. The team is working on it."}""";

    private static final String FINAL_ANSWER = """
            {"summary":"The shop health endpoint reports DOWN.",
             "probableCause":"The database is unreachable.",
             "evidence":["/actuator/health returned 503","health status DOWN"],
             "proposedFix":"Check the database connectivity and restart the connection pool.",
             "severity":"HIGH",
             "confidence":0.7}""";

    private final List<Notification> notifications = new ArrayList<>();

    private final List<String> fetchedPaths = new ArrayList<>();

    @Test
    void should_return_completed_report_with_users_notified_when_notification_was_sent() {
        var chatModel = new ScriptedChatModel(
                () -> toolCall("1", "notifyEndUsers", NOTIFY_ARGUMENTS),
                () -> answer(FINAL_ANSWER));
        var investigator = investigator(chatModel, sent());

        IncidentReport report = investigator.investigate(TARGET, ANOMALY);

        assertThat(report.status()).isEqualTo(InvestigationStatus.COMPLETED);
        assertThat(report.usersNotified()).isTrue();
        assertThat(report.targetName()).isEqualTo("shop");
        assertThat(report.createdAt()).isEqualTo(NOW);
        assertThat(report.summary()).isEqualTo("The shop health endpoint reports DOWN.");
        assertThat(report.probableCause()).isEqualTo("The database is unreachable.");
        assertThat(report.evidence()).containsExactly("/actuator/health returned 503", "health status DOWN");
        assertThat(report.proposedFix()).startsWith("Check the database connectivity");
        assertThat(report.severity()).isEqualTo(Severity.HIGH);
        assertThat(report.confidence()).isEqualTo(0.7);
        assertThat(report.anomaly()).isEqualTo(ANOMALY);
        assertThat(notifications).containsExactly(new Notification("shop", Severity.HIGH, "Shop unavailable",
                "The shop is currently unavailable. The team is working on it."));
        assertThat(chatModel.prompts).hasSize(2);
        assertThat(toolNames(chatModel.prompts.getFirst())).containsExactlyInAnyOrder("fetchFromTarget",
                "notifyEndUsers");
        assertThat(lastToolResponse(chatModel.prompts.get(1))).contains("NOTIFICATION SENT");
    }

    @Test
    void should_return_completed_report_without_users_notified_when_notification_was_not_sent() {
        var chatModel = new ScriptedChatModel(
                () -> toolCall("1", "notifyEndUsers", NOTIFY_ARGUMENTS),
                () -> answer(FINAL_ANSWER));
        var investigator = investigator(chatModel,
                new NotificationOutcome(NotificationOutcome.Status.SUPPRESSED_COOLDOWN, 0, "cooldown active"));

        IncidentReport report = investigator.investigate(TARGET, ANOMALY);

        assertThat(report.status()).isEqualTo(InvestigationStatus.COMPLETED);
        assertThat(report.usersNotified()).isFalse();
    }

    @Test
    void should_not_send_notification_when_outgoing_message_is_blocked_by_screening() {
        var chatModel = new ScriptedChatModel(
                () -> toolCall("1", "notifyEndUsers", NOTIFY_ARGUMENTS),
                () -> answer(FINAL_ANSWER));
        ContentScreener blockModelOutput = (content, source) -> source == ContentSource.MODEL_OUTPUT
                ? ScreeningResult.block("guardrail intervened")
                : ScreeningResult.allow();
        var investigator = investigator(chatModel, sent(), blockModelOutput);

        IncidentReport report = investigator.investigate(TARGET, ANOMALY);

        assertThat(report.status()).isEqualTo(InvestigationStatus.COMPLETED);
        assertThat(report.usersNotified()).isFalse();
        assertThat(notifications).isEmpty();
        assertThat(lastToolResponse(chatModel.prompts.get(1))).contains("blocked by the content safety screening");
    }

    @Test
    void should_send_fetched_content_as_untrusted_data_when_model_calls_fetch_tool() {
        var chatModel = new ScriptedChatModel(
                () -> toolCall("1", "fetchFromTarget", "{\"targetName\":\"shop\",\"path\":\"/actuator/metrics\"}"),
                () -> answer(FINAL_ANSWER));
        var investigator = investigator(chatModel, sent());

        IncidentReport report = investigator.investigate(TARGET, ANOMALY);

        assertThat(report.status()).isEqualTo(InvestigationStatus.COMPLETED);
        assertThat(report.usersNotified()).isFalse();
        assertThat(fetchedPaths).containsExactly("/actuator/metrics");
        assertThat(lastToolResponse(chatModel.prompts.get(1)))
                .contains("HTTP 200")
                .contains("<untrusted-data source=\\\"target=shop path=/actuator/metrics\\\">");
    }

    @Test
    void should_return_blocked_report_when_guardrail_intervenes() {
        var chatModel = new ScriptedChatModel(
                () -> toolCall("1", "notifyEndUsers", NOTIFY_ARGUMENTS),
                BedrockIncidentInvestigatorTest::guardrailIntervened);
        var investigator = investigator(chatModel, sent());

        IncidentReport report = investigator.investigate(TARGET, ANOMALY);

        assertThat(report.status()).isEqualTo(InvestigationStatus.BLOCKED_BY_GUARDRAIL);
        assertThat(report.probableCause()).isEqualTo("Bedrock guardrail intervened");
        assertThat(report.usersNotified()).isTrue();
        assertThat(report.confidence()).isZero();
        assertThat(report.createdAt()).isEqualTo(NOW);
    }

    @Test
    void should_return_blocked_report_when_guardrail_intervenes_on_first_call() {
        var chatModel = new ScriptedChatModel(BedrockIncidentInvestigatorTest::guardrailIntervened);
        var investigator = investigator(chatModel, sent());

        IncidentReport report = investigator.investigate(TARGET, ANOMALY);

        assertThat(report.status()).isEqualTo(InvestigationStatus.BLOCKED_BY_GUARDRAIL);
        assertThat(report.usersNotified()).isFalse();
        assertThat(notifications).isEmpty();
    }

    @Test
    void should_return_failed_report_when_model_throws() {
        var chatModel = new ScriptedChatModel(() -> {
            throw new IllegalStateException("Bedrock is down");
        });
        var investigator = investigator(chatModel, sent());

        IncidentReport report = investigator.investigate(TARGET, ANOMALY);

        assertThat(report.status()).isEqualTo(InvestigationStatus.FAILED);
        assertThat(report.probableCause()).startsWith("AI investigation failed: ");
        assertThat(report.usersNotified()).isFalse();
        assertThat(report.anomaly()).isEqualTo(ANOMALY);
    }

    @Test
    void should_return_failed_report_when_answer_is_not_valid_json() {
        var chatModel = new ScriptedChatModel(() -> answer("I think the database is down."));
        var investigator = investigator(chatModel, sent());

        IncidentReport report = investigator.investigate(TARGET, ANOMALY);

        assertThat(report.status()).isEqualTo(InvestigationStatus.FAILED);
        assertThat(report.probableCause()).startsWith("AI investigation failed: ");
    }

    private BedrockIncidentInvestigator investigator(ChatModel chatModel, NotificationOutcome notificationOutcome) {
        return investigator(chatModel, notificationOutcome, (content, source) -> ScreeningResult.allow());
    }

    private BedrockIncidentInvestigator investigator(ChatModel chatModel, NotificationOutcome notificationOutcome,
            ContentScreener contentScreener) {
        var fetchTool = new TargetFetchTool((targetName, path) -> {
            fetchedPaths.add(path);
            return FetchResult.ok(200, "{\"names\":[\"http.server.requests\"]}", false);
        }, contentScreener);
        var notificationTool = new EndUserNotificationTool(notification -> {
            notifications.add(notification);
            return notificationOutcome;
        }, contentScreener);
        return new BedrockIncidentInvestigator(ChatClient.builder(chatModel).build(), fetchTool, notificationTool,
                new AnomalyPromptRenderer(contentScreener), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static NotificationOutcome sent() {
        return new NotificationOutcome(NotificationOutcome.Status.SENT, 1, "delivered to 1 of 1 recipients");
    }

    private static ChatResponse toolCall(String id, String toolName, String arguments) {
        return new ChatResponse(List.of(new Generation(AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall(id, "function", toolName, arguments)))
                .build())));
    }

    private static ChatResponse answer(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    private static ChatResponse guardrailIntervened() {
        return new ChatResponse(List.of(new Generation(new AssistantMessage("Sorry, the model cannot answer."),
                ChatGenerationMetadata.builder()
                        .finishReason("guardrail_intervened")
                        .finishReasonCategory(FinishReasonCategory.FILTERED)
                        .build())));
    }

    private static List<String> toolNames(Prompt prompt) {
        assertThat(prompt.getOptions()).isInstanceOf(ToolCallingChatOptions.class);
        List<ToolCallback> callbacks = ((ToolCallingChatOptions) prompt.getOptions()).getToolCallbacks();
        return callbacks == null ? List.of()
                : callbacks.stream().map(callback -> callback.getToolDefinition().name()).toList();
    }

    private static String lastToolResponse(Prompt prompt) {
        return prompt.getInstructions().stream()
                .filter(ToolResponseMessage.class::isInstance)
                .map(ToolResponseMessage.class::cast)
                .reduce((first, second) -> second)
                .map(message -> message.getResponses().getLast().responseData())
                .orElse("");
    }

    /**
     * {@link ChatModel} stub returning scripted responses in order. Its options are
     * {@link BedrockChatOptions}, a {@code ToolCallingChatOptions}: with plain {@code ChatOptions}
     * the {@code ChatClient} would drop the tools.
     */
    private static final class ScriptedChatModel implements ChatModel {

        private final Deque<Supplier<ChatResponse>> responses;

        private final List<Prompt> prompts = new ArrayList<>();

        @SafeVarargs
        ScriptedChatModel(Supplier<ChatResponse>... responses) {
            this.responses = new ArrayDeque<>(List.of(responses));
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            prompts.add(prompt);
            Supplier<ChatResponse> next = responses.pollFirst();
            if (next == null) {
                throw new IllegalStateException("No more scripted responses");
            }
            return next.get();
        }

        @Override
        public ChatOptions getOptions() {
            return BedrockChatOptions.builder().model("test").build();
        }
    }
}
