package ch.poc.remediation.domain;

import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Name of a service that can be remediated. The strict pattern keeps path separators, whitespace and free text
 * (a prompt injection channel) out of everything built from it. Being an allowed service is a separate question,
 * answered by the application from its configured allowlist.
 */
public record ServiceName(String value) {

    private static final Pattern PATTERN = Pattern.compile("[a-z0-9-]{1,40}");

    public ServiceName {
        if (value == null || !PATTERN.matcher(value).matches()) {
            // Fixed text on purpose: the rejected value is never echoed.
            throw new IllegalArgumentException("Invalid service name");
        }
    }

    public static Optional<ServiceName> parse(@Nullable String raw) {
        if (raw == null || !PATTERN.matcher(raw).matches()) {
            return Optional.empty();
        }
        return Optional.of(new ServiceName(raw));
    }
}
