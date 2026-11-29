package ch.poc.agentmonitoring.application.domain.model;

/**
 * Kind of deviation found by the deterministic checks.
 */
public enum AnomalyType {

    /** No HTTP response: connection refused, DNS failure, timeout, I/O error. */
    UNREACHABLE,

    /** A response was received with a status different from the expected one. */
    UNEXPECTED_STATUS,

    /** The response took longer than the configured maximum latency. */
    SLOW_RESPONSE,

    /** The response body does not contain the expected text. */
    UNEXPECTED_BODY,

    /** The actuator health document does not report status UP. */
    HEALTH_NOT_UP
}
