package ch.poc.agentmonitoring.application.domain.model;

import java.time.Duration;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * Deterministic rules applied to every check path of a {@link MonitoredTarget}.
 *
 * @param expectedStatus HTTP status code every check path must return (for example 200)
 * @param maxLatency maximum acceptable response time for a check path
 * @param expectedBodyContains when not {@code null}, the response body must contain this text
 * @param expectHealthUp when {@code true}, the response body must be a Spring Boot actuator
 *        health document whose top-level {@code status} is {@code UP}
 */
public record CheckPolicy(
        int expectedStatus,
        Duration maxLatency,
        @Nullable String expectedBodyContains,
        boolean expectHealthUp) {

    public CheckPolicy {
        if (expectedStatus < 100 || expectedStatus > 599) {
            throw new IllegalArgumentException("expectedStatus must be a valid HTTP status code: " + expectedStatus);
        }
        Objects.requireNonNull(maxLatency, "maxLatency");
        if (maxLatency.isNegative() || maxLatency.isZero()) {
            throw new IllegalArgumentException("maxLatency must be positive");
        }
        if (expectedBodyContains != null && expectedBodyContains.isBlank()) {
            expectedBodyContains = null;
        }
    }
}
