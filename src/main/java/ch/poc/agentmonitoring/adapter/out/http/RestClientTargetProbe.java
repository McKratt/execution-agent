package ch.poc.agentmonitoring.adapter.out.http;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;

import ch.poc.agentmonitoring.application.domain.model.MonitoredTarget;
import ch.poc.agentmonitoring.application.domain.model.ProbeResult;
import ch.poc.agentmonitoring.application.port.out.TargetProbe;

/**
 * Deterministic probe of a target check path: one HTTP {@code GET} with the target's
 * {@link RestClient}, recording the status code, the beginning of the body (capped) and the
 * latency until the capped body is read. Network failures are reported in
 * {@link ProbeResult#transportError()}; this class never throws.
 */
final class RestClientTargetProbe implements TargetProbe {

    private static final Logger LOGGER = LoggerFactory.getLogger(RestClientTargetProbe.class);

    private static final int MAX_ERROR_MESSAGE_LENGTH = 200;

    private final TargetRestClients clients;

    private final int maxResponseBytes;

    private final Clock clock;

    RestClientTargetProbe(TargetRestClients clients, int maxResponseBytes, Clock clock) {
        this.clients = clients;
        this.maxResponseBytes = maxResponseBytes;
        this.clock = clock;
    }

    @Override
    public ProbeResult probe(MonitoredTarget target, String checkPath) {
        Instant probedAt = clock.instant();
        long start = System.nanoTime();
        try {
            if (!target.checkPaths().contains(checkPath)) {
                return failure(target, checkPath, probedAt, start, "check path not configured for this target");
            }
            RestClient client = clients.forTarget(target.name()).orElse(null);
            if (client == null) {
                return failure(target, checkPath, probedAt, start, "no HTTP client configured for this target");
            }
            URI uri = TargetRestClients.resolve(target.baseUrl(), checkPath);
            ProbeResult result = client.get()
                    .uri(uri)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        BoundedBodyReader.Body body = BoundedBodyReader.read(response.getBody(), maxResponseBytes);
                        Duration latency = Duration.ofNanos(System.nanoTime() - start);
                        return new ProbeResult(target.name(), checkPath, probedAt, status, latency, body.text(), null);
                    });
            LOGGER.debug("Probed target {} path {}: status {} in {} ms", target.name(), checkPath,
                    result.statusCode(), result.latency().toMillis());
            return result;
        }
        catch (RuntimeException exception) {
            Throwable cause = TargetRestClients.rootCause(exception);
            String message = cause.getMessage();
            String error = cause.getClass().getSimpleName()
                    + (message == null || message.isBlank() ? "" : ": " + truncate(message));
            LOGGER.debug("Probe of target {} path {} failed: {}", target.name(), checkPath,
                    cause.getClass().getSimpleName());
            return failure(target, checkPath, probedAt, start, error);
        }
    }

    private static ProbeResult failure(MonitoredTarget target, String checkPath, Instant probedAt, long start,
            String error) {
        return new ProbeResult(target.name(), checkPath, probedAt, null, Duration.ofNanos(System.nanoTime() - start),
                "", error);
    }

    private static String truncate(String message) {
        // Single line, and never any URL user-info (user:password@host).
        String singleLine = message.replaceAll("[\\r\\n\\t]+", " ").replaceAll("//[^/@\\s]*@", "//***@").strip();
        return singleLine.length() <= MAX_ERROR_MESSAGE_LENGTH ? singleLine
                : singleLine.substring(0, MAX_ERROR_MESSAGE_LENGTH);
    }
}
