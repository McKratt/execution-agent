package ch.poc.agentmonitoring.application.domain.model;

import java.util.Objects;

/**
 * One deterministic observation that makes a probe result anomalous.
 *
 * @param type the kind of deviation
 * @param path the check path concerned
 * @param description short, factual, human-readable description (for example
 *        "expected status 200 but got 503")
 */
public record Finding(AnomalyType type, String path, String description) {

    public Finding {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(description, "description");
    }
}
