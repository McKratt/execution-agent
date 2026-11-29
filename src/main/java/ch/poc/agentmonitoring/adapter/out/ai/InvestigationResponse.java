package ch.poc.agentmonitoring.adapter.out.ai;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import org.jspecify.annotations.Nullable;

/**
 * Structured output requested from the model (converted by Spring AI's
 * {@code BeanOutputConverter}; the descriptions end up in the JSON schema sent to the model).
 * <p>
 * There is deliberately no {@code usersNotified} field: it is derived from the
 * {@link InvestigationSession}, never from the model. {@code confidence} is boxed so that a
 * missing or {@code null} value never fails the conversion (Jackson 3 enables
 * {@code FAIL_ON_NULL_FOR_PRIMITIVES} by default); a missing value means 0.
 */
@JsonClassDescription("Analysis of an incident detected on a monitored application")
record InvestigationResponse(
        @JsonPropertyDescription("One or two sentences describing the incident") @Nullable String summary,
        @JsonPropertyDescription("Most likely root cause") @Nullable String probableCause,
        @JsonPropertyDescription("Factual observations supporting the cause") @Nullable List<String> evidence,
        @JsonPropertyDescription("Proposed remediation for the operators; it will not be executed automatically")
        @Nullable String proposedFix,
        @JsonPropertyDescription("Impact for end users: one of LOW, MEDIUM, HIGH, CRITICAL") @Nullable String severity,
        @JsonPropertyDescription("Confidence in the analysis, between 0.0 and 1.0") @Nullable Double confidence) {
}
