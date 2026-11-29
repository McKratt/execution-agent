package ch.poc.remediation.adapter.out.audit;

import ch.poc.remediation.application.port.out.AuditEvent;
import ch.poc.remediation.application.port.out.AuditTrail;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Writes one structured line per decision to the {@code remediation.audit} logger (key=value, to be shipped to the
 * log platform). It receives validated values only, never a token, a secret or a body of the target. The values that
 * come from claims are cleaned of control characters and quotes, so a claim cannot forge a second line.
 */
final class LoggingAuditTrail implements AuditTrail {

    static final String LOGGER_NAME = "remediation.audit";

    private static final Logger audit = LoggerFactory.getLogger(LOGGER_NAME);
    private static final Logger own = LoggerFactory.getLogger(LoggingAuditTrail.class);

    @Override
    public void record(AuditEvent event) {
        try {
            var caller = event.caller();
            audit.info("audit at={} sub={} azp={} jti={} action={} service={} replicas={} decision={} downstream={} reason={} httpStatus={}",
                    event.at(), clean(caller.subject()), clean(caller.authorizedParty()), clean(caller.tokenId()),
                    event.action(), event.service() == null ? "-" : event.service().value(),
                    event.replicas() == null ? "-" : event.replicas(), event.decision(), event.downstream(),
                    event.failure() == null ? "-" : event.failure(),
                    event.downstreamStatus() == null ? "-" : event.downstreamStatus());
        }
        catch (RuntimeException failure) {
            own.error("Audit line could not be written ({})", failure.getClass().getSimpleName());
        }
    }

    private static String clean(@Nullable String claim) {
        if (claim == null || claim.isEmpty()) {
            return "-";
        }
        var cleaned = new StringBuilder(Math.min(claim.length(), 128));
        claim.codePoints().limit(128).forEach(codePoint -> cleaned
            .appendCodePoint(Character.isISOControl(codePoint) || Character.isWhitespace(codePoint)
                    || codePoint == '"' || codePoint == '=' ? '_' : codePoint));
        return cleaned.toString();
    }
}
