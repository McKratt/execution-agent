package ch.poc.remediation.application.port.in;

/** Closed set of answers of a use case. The user (and the model) only ever sees one of these. */
public enum Outcome {
    DONE,
    DRY_RUN,
    DENIED,
    UNKNOWN_SERVICE,
    INVALID_INPUT,
    COOLDOWN,
    RATE_LIMITED,
    UPSTREAM_UNAVAILABLE
}
