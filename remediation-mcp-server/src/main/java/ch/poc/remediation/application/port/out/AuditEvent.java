package ch.poc.remediation.application.port.out;

import ch.poc.remediation.application.port.in.Outcome;
import ch.poc.remediation.domain.ActionKind;
import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.ServiceName;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * One decision, for the audit trail. Holds validated values only: {@code service} is empty when the requested name
 * was malformed, and nothing here is a token, a secret or a body returned by the target. When the target could not
 * be used, {@code failure} says why (closed set) and {@code downstreamStatus} gives the HTTP status, if there was one.
 */
public record AuditEvent(Instant at, Caller caller, ActionKind action, @Nullable ServiceName service,
        @Nullable Integer replicas, Outcome decision, Downstream downstream, @Nullable FailureReason failure,
        @Nullable Integer downstreamStatus) {

    /** An event without failure detail. */
    public AuditEvent(Instant at, Caller caller, ActionKind action, @Nullable ServiceName service,
            @Nullable Integer replicas, Outcome decision, Downstream downstream) {
        this(at, caller, action, service, replicas, decision, downstream, null, null);
    }

    /** What happened on the target side. */
    public enum Downstream {
        NOT_CALLED,
        STATUS_READ,
        ACCEPTED,
        DRY_RUN,
        UNAVAILABLE
    }
}
