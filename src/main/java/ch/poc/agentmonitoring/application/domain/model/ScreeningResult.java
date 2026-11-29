package ch.poc.agentmonitoring.application.domain.model;

import java.util.Objects;

/**
 * Verdict of the content screening (Bedrock guardrail) on untrusted content before it is shown
 * to the LLM. Screening fails closed: only {@link Verdict#ALLOWED} content may be passed on.
 *
 * @param verdict the verdict
 * @param detail short technical explanation (for logs; may be shown to the LLM)
 */
public record ScreeningResult(Verdict verdict, String detail) {

    public enum Verdict {
        /** The guardrail did not intervene. */
        ALLOWED,
        /** The guardrail intervened (for instance a prompt attack was detected). */
        BLOCKED,
        /** The guardrail could not be called (error, throttling, timeout). */
        UNAVAILABLE
    }

    public ScreeningResult {
        Objects.requireNonNull(verdict, "verdict");
        detail = Objects.requireNonNullElse(detail, "");
    }

    public static ScreeningResult allow() {
        return new ScreeningResult(Verdict.ALLOWED, "");
    }

    public static ScreeningResult block(String detail) {
        return new ScreeningResult(Verdict.BLOCKED, detail);
    }

    public static ScreeningResult unavailable(String detail) {
        return new ScreeningResult(Verdict.UNAVAILABLE, detail);
    }

    /**
     * @return {@code true} only for {@link Verdict#ALLOWED}
     */
    public boolean isAllowed() {
        return verdict == Verdict.ALLOWED;
    }
}
