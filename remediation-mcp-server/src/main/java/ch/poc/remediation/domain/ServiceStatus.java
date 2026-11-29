package ch.poc.remediation.domain;

import java.util.Objects;

/** State and number of replicas of a service, as built by the application from the target's answer. */
public record ServiceStatus(ServiceState state, int replicas) {

    public ServiceStatus {
        Objects.requireNonNull(state, "state must not be null");
        if (replicas < 0) {
            throw new IllegalArgumentException("replicas must not be negative");
        }
    }
}
