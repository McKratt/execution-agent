package ch.poc.agentmonitoring.application.domain.model;

/**
 * How the AI investigation of an anomaly ended.
 */
public enum InvestigationStatus {

    /** The AI investigator produced a structured report. */
    COMPLETED,

    /** The Bedrock guardrail intervened on the model call; no AI analysis is available. */
    BLOCKED_BY_GUARDRAIL,

    /** The AI investigation failed (model error, timeout, invalid output, tool call limit...). */
    FAILED,

    /** The anomaly was not sent to the AI investigator (for instance still in cooldown). */
    NOT_INVESTIGATED
}
