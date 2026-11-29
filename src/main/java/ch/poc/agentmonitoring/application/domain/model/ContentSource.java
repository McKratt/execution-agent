package ch.poc.agentmonitoring.application.domain.model;

/**
 * Where the text given to a {@code ContentScreener} comes from, which decides the policies the
 * screening applies.
 */
public enum ContentSource {

    /**
     * Untrusted text coming from a monitored application (probe body excerpts, transport error
     * details, fetched bodies) that is about to be shown to the LLM. Screened as guardrail input
     * (prompt-attack filter).
     */
    UNTRUSTED_INPUT,

    /**
     * Text written by the LLM that is about to leave the system (the subject and body of an
     * end-user e-mail). Screened as guardrail output (content and sensitive-information filters).
     */
    MODEL_OUTPUT
}
