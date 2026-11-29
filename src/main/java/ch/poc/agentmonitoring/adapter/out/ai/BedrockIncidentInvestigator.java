package ch.poc.agentmonitoring.adapter.out.ai;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ContentFilteredException;

import ch.poc.agentmonitoring.application.domain.model.Anomaly;
import ch.poc.agentmonitoring.application.domain.model.IncidentReport;
import ch.poc.agentmonitoring.application.domain.model.InvestigationStatus;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTarget;
import ch.poc.agentmonitoring.application.domain.model.Severity;
import ch.poc.agentmonitoring.application.port.out.IncidentInvestigator;

/**
 * {@link IncidentInvestigator} backed by a Spring AI {@link ChatClient} on Amazon Bedrock
 * Converse: the model analyses the anomaly, may read more data and warn end users through its
 * tools, and answers with a structured {@link InvestigationResponse}.
 * <p>
 * Never throws: a guardrail intervention yields a {@code BLOCKED_BY_GUARDRAIL} report and any
 * other failure a {@code FAILED} report, both built from the deterministic findings. Whether end
 * users were notified always comes from the {@link InvestigationSession}. Prompts and answers are
 * never logged.
 */
final class BedrockIncidentInvestigator implements IncidentInvestigator {

    private static final Logger LOG = LoggerFactory.getLogger(BedrockIncidentInvestigator.class);

    private final ChatClient chatClient;

    private final TargetFetchTool fetchTool;

    private final EndUserNotificationTool notificationTool;

    private final AnomalyPromptRenderer renderer;

    private final Clock clock;

    BedrockIncidentInvestigator(ChatClient chatClient, TargetFetchTool fetchTool,
            EndUserNotificationTool notificationTool, AnomalyPromptRenderer renderer, Clock clock) {
        this.chatClient = Objects.requireNonNull(chatClient, "chatClient");
        this.fetchTool = Objects.requireNonNull(fetchTool, "fetchTool");
        this.notificationTool = Objects.requireNonNull(notificationTool, "notificationTool");
        this.renderer = Objects.requireNonNull(renderer, "renderer");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public IncidentReport investigate(MonitoredTarget target, Anomaly anomaly) {
        var session = new InvestigationSession(target.name());
        long start = System.nanoTime();
        try {
            InvestigationResponse response = chatClient.prompt()
                    // Plain text without params: no template rendering of untrusted content.
                    .user(renderer.render(target, anomaly))
                    .tools(fetchTool, notificationTool)
                    .toolContext(Map.of(InvestigationSession.TOOL_CONTEXT_KEY, session))
                    .call()
                    .entity(InvestigationResponse.class);
            if (response == null) {
                LOG.warn("AI investigation of target {} returned an empty answer", target.name());
                return IncidentReport.withoutAiAnalysis(anomaly, InvestigationStatus.FAILED, "empty model answer",
                        clock.instant()).withUsersNotified(session.usersNotified());
            }
            LOG.info("AI investigation of target {} completed in {} ms ({} fetch(es), users notified: {})",
                    target.name(), elapsedMillis(start), session.fetchCount(), session.usersNotified());
            double confidence = response.confidence() == null ? 0.0 : response.confidence();
            return new IncidentReport(target.name(), clock.instant(), InvestigationStatus.COMPLETED,
                    response.summary(), response.probableCause(), response.evidence(), response.proposedFix(),
                    Severity.parseOrDefault(response.severity(), Severity.MEDIUM), confidence,
                    session.usersNotified(), anomaly);
        }
        catch (ContentFilteredException exception) {
            LOG.warn("AI investigation of target {} blocked by the Bedrock guardrail (finish reason: {})",
                    target.name(), exception.getFinishReason());
            return IncidentReport.withoutAiAnalysis(anomaly, InvestigationStatus.BLOCKED_BY_GUARDRAIL,
                    "Bedrock guardrail intervened", clock.instant()).withUsersNotified(session.usersNotified());
        }
        catch (RuntimeException exception) {
            LOG.warn("AI investigation of target {} failed: {}", target.name(), exception.getClass().getSimpleName());
            return IncidentReport.withoutAiAnalysis(anomaly, InvestigationStatus.FAILED,
                    "AI investigation failed: " + exception.getClass().getSimpleName(), clock.instant())
                    .withUsersNotified(session.usersNotified());
        }
    }

    private static long elapsedMillis(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
