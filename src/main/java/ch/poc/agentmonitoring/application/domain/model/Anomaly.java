package ch.poc.agentmonitoring.application.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * A problem detected deterministically on one target during one monitoring cycle.
 *
 * @param targetName name of the target
 * @param detectedAt when the anomaly was detected
 * @param findings the deviations found, never empty
 * @param probeResults every probe result of the cycle for this target (anomalous or not)
 */
public record Anomaly(String targetName, Instant detectedAt, List<Finding> findings, List<ProbeResult> probeResults) {

    public Anomaly {
        Objects.requireNonNull(targetName, "targetName");
        Objects.requireNonNull(detectedAt, "detectedAt");
        findings = List.copyOf(findings);
        probeResults = List.copyOf(probeResults);
        if (findings.isEmpty()) {
            throw new IllegalArgumentException("An anomaly needs at least one finding");
        }
    }

    /**
     * Stable identity of the anomaly used for de-duplication: the sorted set of
     * {@code TYPE@path} of its findings. Two cycles that see the same problem produce the same
     * fingerprint.
     *
     * @return the fingerprint, never empty
     */
    public String fingerprint() {
        return findings.stream()
                .map(finding -> finding.type().name() + "@" + finding.path())
                .distinct()
                .sorted()
                .collect(Collectors.joining(","));
    }

    /**
     * @return whether at least one finding is of the given type
     */
    public boolean has(AnomalyType type) {
        return findings.stream().anyMatch(finding -> finding.type() == type);
    }
}
