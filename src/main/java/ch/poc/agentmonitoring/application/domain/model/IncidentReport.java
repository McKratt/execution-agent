package ch.poc.agentmonitoring.application.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Result of the analysis of an {@link Anomaly}: what happened, why, and what to do.
 * <p>
 * The agent only <em>proposes</em> a fix; it never executes it.
 *
 * @param targetName name of the target
 * @param createdAt when the report was produced
 * @param status how the investigation ended
 * @param summary one or two sentences describing the incident
 * @param probableCause the most likely root cause
 * @param evidence factual observations supporting the cause (status codes, log lines,
 *        metric values...), as plain text items
 * @param proposedFix the remediation proposed to the operators (never executed by the agent)
 * @param severity impact for the end users
 * @param confidence confidence of the analysis between 0.0 and 1.0 (clamped)
 * @param usersNotified {@code true} only if at least one e-mail was actually sent to end users
 *        during this investigation (set from the notifier outcome, never from an LLM claim)
 * @param anomaly the deterministic anomaly that triggered the investigation
 */
public record IncidentReport(
        String targetName,
        Instant createdAt,
        InvestigationStatus status,
        String summary,
        String probableCause,
        List<String> evidence,
        String proposedFix,
        Severity severity,
        double confidence,
        boolean usersNotified,
        Anomaly anomaly) {

    public IncidentReport {
        Objects.requireNonNull(targetName, "targetName");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(anomaly, "anomaly");
        summary = Objects.requireNonNullElse(summary, "");
        probableCause = Objects.requireNonNullElse(probableCause, "");
        proposedFix = Objects.requireNonNullElse(proposedFix, "");
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
        confidence = Double.isNaN(confidence) ? 0.0 : Math.clamp(confidence, 0.0, 1.0);
    }

    /**
     * @param notified whether end users were actually notified
     * @return a copy of this report with {@link #usersNotified()} set to {@code notified}
     */
    public IncidentReport withUsersNotified(boolean notified) {
        return new IncidentReport(targetName, createdAt, status, summary, probableCause, evidence, proposedFix,
                severity, confidence, notified, anomaly);
    }

    /**
     * Builds a report for an anomaly that has no AI analysis (guardrail intervention, AI
     * failure, or not sent to the AI). The summary and evidence are derived from the
     * deterministic findings only.
     *
     * @param anomaly the anomaly
     * @param status why there is no AI analysis; must not be {@link InvestigationStatus#COMPLETED}
     * @param reason short technical reason, stored as the probable cause
     * @param at creation time of the report
     * @return a report with confidence 0 and {@code usersNotified == false}
     */
    public static IncidentReport withoutAiAnalysis(Anomaly anomaly, InvestigationStatus status, String reason,
            Instant at) {
        if (status == InvestigationStatus.COMPLETED) {
            throw new IllegalArgumentException("A report without AI analysis cannot be COMPLETED");
        }
        List<String> evidence = anomaly.findings().stream()
                .map(finding -> finding.type() + " on " + finding.path() + ": " + finding.description())
                .toList();
        Severity severity = anomaly.has(AnomalyType.UNREACHABLE) || anomaly.has(AnomalyType.HEALTH_NOT_UP)
                ? Severity.HIGH
                : Severity.MEDIUM;
        return new IncidentReport(anomaly.targetName(), at, status,
                "Deterministic checks detected " + anomaly.findings().size() + " problem(s) on "
                        + anomaly.targetName() + "; no AI analysis available.",
                reason, evidence, "Investigate manually using the evidence above.", severity, 0.0, false, anomaly);
    }
}
