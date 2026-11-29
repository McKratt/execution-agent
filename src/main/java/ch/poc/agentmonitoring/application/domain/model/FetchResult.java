package ch.poc.agentmonitoring.application.domain.model;

import java.util.Objects;

/**
 * Result of a read-only HTTP GET performed on behalf of the AI agent.
 * <p>
 * The {@code body} is UNTRUSTED data coming from the monitored application: it must be screened
 * and wrapped before being shown to the LLM.
 *
 * @param status the outcome
 * @param httpStatus HTTP status code, {@code 0} when no response was received
 * @param body the response body, capped by the adapter; empty unless {@code status == OK}
 * @param truncated whether the body was cut at the size cap
 * @param detail short explanation for non-OK outcomes, safe to show to the LLM
 */
public record FetchResult(Status status, int httpStatus, String body, boolean truncated, String detail) {

    public enum Status {
        /** A response was received (whatever its HTTP status). */
        OK,
        /** No target with this name is configured. */
        UNKNOWN_TARGET,
        /** The path is not relative or not covered by the target's allowed paths. */
        PATH_NOT_ALLOWED,
        /** Connection, timeout or I/O failure. */
        ERROR
    }

    public FetchResult {
        Objects.requireNonNull(status, "status");
        body = Objects.requireNonNullElse(body, "");
        detail = Objects.requireNonNullElse(detail, "");
    }

    public static FetchResult ok(int httpStatus, String body, boolean truncated) {
        return new FetchResult(Status.OK, httpStatus, body, truncated, "");
    }

    public static FetchResult rejected(Status status, String detail) {
        if (status == Status.OK) {
            throw new IllegalArgumentException("A rejection cannot have status OK");
        }
        return new FetchResult(status, 0, "", false, detail);
    }
}
