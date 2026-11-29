package ch.poc.agentmonitoring.application.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

/**
 * Raw outcome of one deterministic HTTP GET on a check path. Interpreting it is the job of the
 * domain anomaly detection, not of the probe.
 *
 * @param targetName name of the probed target
 * @param path probed relative path
 * @param probedAt when the request was sent
 * @param statusCode HTTP status code, {@code null} when no response was received
 * @param latency time until the response was fully read (or until the failure)
 * @param bodyExcerpt beginning of the response body, capped by the adapter (never {@code null})
 * @param transportError description of a connection/timeout/IO failure, {@code null} when a
 *        response was received
 */
public record ProbeResult(
        String targetName,
        String path,
        Instant probedAt,
        @Nullable Integer statusCode,
        Duration latency,
        String bodyExcerpt,
        @Nullable String transportError) {

    /** Leading exception simple name of a transport error ({@code "HttpTimeoutException: ..."}). */
    private static final Pattern ERROR_TYPE = Pattern.compile("([A-Za-z_$][A-Za-z0-9_$]{0,79})(?::|$)");

    public ProbeResult {
        Objects.requireNonNull(targetName, "targetName");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(probedAt, "probedAt");
        Objects.requireNonNull(latency, "latency");
        bodyExcerpt = bodyExcerpt == null ? "" : bodyExcerpt;
    }

    /**
     * @return {@code true} when an HTTP response was received
     */
    public boolean reachable() {
        return transportError == null && statusCode != null;
    }

    /**
     * The trusted part of {@link #transportError()}: its leading exception type, produced by the
     * agent itself.
     *
     * @return for example {@code HttpTimeoutException}; {@code "transport error"} when the error
     *         does not start with a Java identifier followed by {@code ':'} or the end; empty when a
     *         response was received
     */
    public String transportErrorType() {
        if (transportError == null) {
            return reachable() ? "" : "transport error";
        }
        Matcher matcher = ERROR_TYPE.matcher(transportError);
        return matcher.lookingAt() ? matcher.group(1) : "transport error";
    }

    /**
     * The rest of {@link #transportError()} after the exception type. It is UNTRUSTED: exception
     * messages may echo bytes sent by the target, so it must be screened and wrapped before being
     * shown to the LLM.
     *
     * @return the message part, possibly empty, never {@code null}
     */
    public String transportErrorDetail() {
        if (transportError == null) {
            return "";
        }
        Matcher matcher = ERROR_TYPE.matcher(transportError);
        String rest = matcher.lookingAt() ? transportError.substring(matcher.end(1)) : transportError;
        if (rest.startsWith(":")) {
            rest = rest.substring(1);
        }
        return rest.strip();
    }
}
