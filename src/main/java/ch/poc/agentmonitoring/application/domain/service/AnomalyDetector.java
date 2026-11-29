package ch.poc.agentmonitoring.application.domain.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ch.poc.agentmonitoring.application.domain.model.Anomaly;
import ch.poc.agentmonitoring.application.domain.model.AnomalyType;
import ch.poc.agentmonitoring.application.domain.model.CheckPolicy;
import ch.poc.agentmonitoring.application.domain.model.Finding;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTarget;
import ch.poc.agentmonitoring.application.domain.model.ProbeResult;

import org.jspecify.annotations.Nullable;

/**
 * Applies the deterministic {@link CheckPolicy} of a target to its probe results and turns the
 * deviations into an {@link Anomaly}. No AI is involved here: only an anomaly found by this class
 * can trigger an investigation.
 * <p>
 * Finding descriptions never contain response body content (they are shown to the LLM and to
 * operators).
 */
public final class AnomalyDetector {

    private static final Pattern HEALTH_STATUS = Pattern.compile("\"status\"\\s*:\\s*\"([A-Z_]+)\"");

    /**
     * Standard Spring Boot health statuses. Any other value comes verbatim from the target and is
     * not put in the finding description (which reaches the LLM without screening).
     */
    private static final Set<String> STANDARD_HEALTH_STATUSES = Set.of("UP", "DOWN", "OUT_OF_SERVICE", "UNKNOWN");


    /**
     * @param target the probed target
     * @param results the probe results of the current cycle for this target
     * @param now detection time
     * @return the anomaly, or empty when every result satisfies the check policy
     */
    public Optional<Anomaly> detect(MonitoredTarget target, List<ProbeResult> results, Instant now) {
        CheckPolicy policy = target.checkPolicy();
        List<Finding> findings = new ArrayList<>();
        for (ProbeResult result : results) {
            findings.addAll(check(policy, result));
        }
        if (findings.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Anomaly(target.name(), now, findings, results));
    }

    private static List<Finding> check(CheckPolicy policy, ProbeResult result) {
        String path = result.path();
        if (!result.reachable()) {
            // Only the error type: the rest of the transport error may echo bytes sent by the
            // target, so it is shown to the LLM only screened and wrapped as untrusted data.
            return List.of(new Finding(AnomalyType.UNREACHABLE, path,
                    "no response: " + result.transportErrorType()));
        }
        List<Finding> findings = new ArrayList<>();
        int status = result.statusCode();
        if (status != policy.expectedStatus()) {
            findings.add(new Finding(AnomalyType.UNEXPECTED_STATUS, path,
                    "expected status " + policy.expectedStatus() + " but got " + status));
        }
        Duration latency = result.latency();
        if (latency.compareTo(policy.maxLatency()) > 0) {
            findings.add(new Finding(AnomalyType.SLOW_RESPONSE, path,
                    "response took " + latency.toMillis() + " ms (max " + policy.maxLatency().toMillis() + " ms)"));
        }
        String expectedText = policy.expectedBodyContains();
        if (expectedText != null && !result.bodyExcerpt().contains(expectedText)) {
            findings.add(new Finding(AnomalyType.UNEXPECTED_BODY, path,
                    "response body does not contain the expected text"));
        }
        if (policy.expectHealthUp()) {
            String healthStatus = healthStatus(result.bodyExcerpt());
            if (!"UP".equals(healthStatus)) {
                findings.add(new Finding(AnomalyType.HEALTH_NOT_UP, path,
                        "health status is " + describe(healthStatus)));
            }
        }
        return findings;
    }

    /**
     * @return the first {@code "status": "VALUE"} of the body (upper-case letters and
     *         underscores only), or {@code null} when absent
     */
    private static @Nullable String healthStatus(String body) {
        Matcher matcher = HEALTH_STATUS.matcher(body);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String describe(@Nullable String healthStatus) {
        if (healthStatus == null) {
            return "'missing'";
        }
        return STANDARD_HEALTH_STATUSES.contains(healthStatus) ? healthStatus : "a non-standard value";
    }
}
