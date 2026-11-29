package ch.poc.agentmonitoring.adapter.out.ai;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.ai.chat.model.ToolContext;

import ch.poc.agentmonitoring.application.domain.model.NotificationOutcome;

/**
 * State of one investigation, shared with the tools through the Spring AI {@link ToolContext}:
 * the target under investigation, the notification outcomes and the number of fetches.
 * <p>
 * Whether end users were notified is derived from the notifier outcomes recorded here, never
 * from what the model claims.
 */
final class InvestigationSession {

    static final String TOOL_CONTEXT_KEY = "investigationSession";

    private final String targetName;

    private final List<NotificationOutcome> notificationOutcomes = new CopyOnWriteArrayList<>();

    private final AtomicInteger fetchCount = new AtomicInteger();

    InvestigationSession(String targetName) {
        this.targetName = Objects.requireNonNull(targetName, "targetName");
    }

    /**
     * @param toolContext the tool context of the current tool call
     * @return the session stored under {@link #TOOL_CONTEXT_KEY}
     * @throws IllegalStateException when the tool context holds no session (configuration error)
     */
    static InvestigationSession from(ToolContext toolContext) {
        Object session = toolContext == null ? null : toolContext.getContext().get(TOOL_CONTEXT_KEY);
        if (session instanceof InvestigationSession investigationSession) {
            return investigationSession;
        }
        throw new IllegalStateException("No investigation session in the tool context");
    }

    String targetName() {
        return targetName;
    }

    void recordNotification(NotificationOutcome outcome) {
        notificationOutcomes.add(Objects.requireNonNull(outcome, "outcome"));
    }

    /**
     * @return whether a notification was already attempted in this investigation
     */
    boolean notificationAttempted() {
        return !notificationOutcomes.isEmpty();
    }

    /**
     * @return {@code true} only if at least one recorded outcome is {@code SENT}
     */
    boolean usersNotified() {
        return notificationOutcomes.stream().anyMatch(NotificationOutcome::sent);
    }

    void recordFetch() {
        fetchCount.incrementAndGet();
    }

    int fetchCount() {
        return fetchCount.get();
    }

    @Override
    public String toString() {
        return "InvestigationSession[targetName=" + targetName + ", fetchCount=" + fetchCount.get()
                + ", notifications=" + notificationOutcomes.size() + "]";
    }
}
