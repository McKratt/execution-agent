package ch.poc.remediation.adapter.in.mcp;

import ch.poc.remediation.application.port.in.Outcome;
import ch.poc.remediation.application.port.in.RemediationResult;
import ch.poc.remediation.domain.ServiceState;
import org.jspecify.annotations.Nullable;

/**
 * What the model receives: a closed outcome, a fixed text per outcome, and numbers or enums decided by the server.
 * Never free text of the target service, never an echo of the input, never the message of an exception.
 */
record ToolResponse(Outcome outcome, String message, @Nullable ServiceState state, @Nullable Integer replicas) {

    static ToolResponse from(RemediationResult result) {
        return new ToolResponse(result.outcome(), messageOf(result.outcome()), result.state(), result.replicas());
    }

    /** The answer when something unexpected happens inside the server: closed, with no detail. */
    static ToolResponse failure() {
        return from(RemediationResult.of(Outcome.UPSTREAM_UNAVAILABLE));
    }

    static String messageOf(Outcome outcome) {
        return switch (outcome) {
            case DONE -> "The request was carried out.";
            case DRY_RUN -> "Dry-run mode: the request was checked but nothing was changed.";
            case DENIED -> "You are not allowed to do this.";
            case UNKNOWN_SERVICE -> "This service is not managed by this server.";
            case INVALID_INPUT -> "The request is invalid.";
            case COOLDOWN -> "The same request was made recently: wait before repeating it.";
            case RATE_LIMITED -> "Too many requests: wait before trying again.";
            case UPSTREAM_UNAVAILABLE -> "The target service is unavailable or the request could not be completed.";
        };
    }
}
