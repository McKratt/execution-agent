package ch.poc.remediation.application.port.out;

/** {@link #DRY_RUN} runs everything but the call that changes the target service. */
public enum ExecutionMode {
    EXECUTE,
    DRY_RUN
}
