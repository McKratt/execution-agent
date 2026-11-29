package ch.poc.remediation.domain;

/** Closed set of states reported to the user; anything else the target says becomes {@link #UNKNOWN}. */
public enum ServiceState {
    RUNNING,
    DEGRADED,
    STOPPED,
    UNKNOWN
}
