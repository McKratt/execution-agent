package ch.poc.remediation.application.port.out;

/**
 * Why the target service could not be used. A closed set for the audit trail and the logs only: it is never given to
 * the model, and it carries no message, no body and no token.
 */
public enum FailureReason {
    /** No authenticated JWT in the security context of the request. */
    NO_SECURITY_CONTEXT,
    /** The JWT of the security context is not the caller's. */
    SUBJECT_MISMATCH,
    /** The identity provider answered the token exchange with an HTTP error status. */
    TOKEN_EXCHANGE_REFUSED,
    /** The token exchange failed at network level (connection, timeout). */
    TOKEN_EXCHANGE_IO,
    /** The identity provider answered 2xx but without a usable token. */
    TOKEN_EXCHANGE_INVALID_RESPONSE,
    /** The target answered with an HTTP status that is not a success (4xx, 5xx, or a redirect that is not followed). */
    TARGET_STATUS,
    /** The call to the target failed at network level (connection, timeout). */
    TARGET_IO,
    /** The target answered 2xx but with a body that cannot be used. */
    TARGET_INVALID_RESPONSE,
    /** Anything else. */
    UNEXPECTED
}
