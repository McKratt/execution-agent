package ch.poc.agentmonitoring.application.domain.model;

/**
 * Severity of an incident, from the end users' point of view.
 */
public enum Severity {

    /** Degradation without visible impact for end users. */
    LOW,

    /** Partial or intermittent impact for end users. */
    MEDIUM,

    /** Major feature unavailable or strongly degraded for end users. */
    HIGH,

    /** Application unavailable for end users. */
    CRITICAL;

    /**
     * Lenient parsing used for values produced outside the domain (for instance by the LLM).
     *
     * @param value the value to parse, case-insensitive, may be {@code null}
     * @param fallback the value returned when {@code value} is {@code null} or unknown
     * @return the matching severity or {@code fallback}
     */
    public static Severity parseOrDefault(String value, Severity fallback) {
        if (value == null) {
            return fallback;
        }
        for (Severity severity : values()) {
            if (severity.name().equalsIgnoreCase(value.strip())) {
                return severity;
            }
        }
        return fallback;
    }
}
