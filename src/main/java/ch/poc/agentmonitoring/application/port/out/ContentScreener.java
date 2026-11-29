package ch.poc.agentmonitoring.application.port.out;

import ch.poc.agentmonitoring.application.domain.model.ContentSource;
import ch.poc.agentmonitoring.application.domain.model.ScreeningResult;

/**
 * Screens text with the content-safety guardrail. Two uses, distinguished by the
 * {@link ContentSource}: untrusted content from a monitored application before it is shown to the
 * LLM (prompt attacks), and text written by the LLM before it leaves the system (end-user
 * e-mails). Fails closed.
 */
public interface ContentScreener {

    /**
     * Never throws: errors are reported as {@link ScreeningResult.Verdict#UNAVAILABLE}.
     *
     * @param content the text to screen
     * @param source where the text comes from
     * @return the verdict, never {@code null}
     */
    ScreeningResult screen(String content, ContentSource source);
}
