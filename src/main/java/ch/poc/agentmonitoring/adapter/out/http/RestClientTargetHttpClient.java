package ch.poc.agentmonitoring.adapter.out.http;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import ch.poc.agentmonitoring.application.domain.model.FetchResult;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTarget;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTargets;
import ch.poc.agentmonitoring.application.port.out.TargetHttpClient;

/**
 * Read-only HTTP {@code GET} on a configured target on behalf of the AI agent.
 * <p>
 * Security rules enforced here: the target must be configured; the path must be accepted by
 * {@link MonitoredTarget#isPathAllowed(String)} (relative, safe characters, allowlisted prefix on
 * a segment boundary) before any request is made; the URI is the configured base URL plus that
 * path; only {@code GET}, no request body, no caller-provided header; redirects are not followed
 * (a 3xx is returned as is); non-text bodies are omitted; text bodies are capped. The returned
 * body is untrusted. This class never throws.
 */
final class RestClientTargetHttpClient implements TargetHttpClient {

    static final String NON_TEXT_PLACEHOLDER = "[non-text content omitted]";

    private static final Logger LOGGER = LoggerFactory.getLogger(RestClientTargetHttpClient.class);

    private final TargetRestClients clients;

    private final MonitoredTargets monitoredTargets;

    private final int maxResponseBytes;

    RestClientTargetHttpClient(TargetRestClients clients, MonitoredTargets monitoredTargets, int maxResponseBytes) {
        this.clients = clients;
        this.monitoredTargets = monitoredTargets;
        this.maxResponseBytes = maxResponseBytes;
    }

    @Override
    public FetchResult get(String targetName, String relativePath) {
        try {
            Optional<MonitoredTarget> found = monitoredTargets.byName(targetName);
            if (found.isEmpty()) {
                return FetchResult.rejected(FetchResult.Status.UNKNOWN_TARGET, "unknown target");
            }
            MonitoredTarget target = found.get();
            if (!target.isPathAllowed(relativePath)) {
                LOGGER.info("Fetch refused on target {}: path not allowed", target.name());
                return FetchResult.rejected(FetchResult.Status.PATH_NOT_ALLOWED,
                        "path not allowed; allowed prefixes: " + target.allowedPaths());
            }
            Optional<RestClient> client = clients.forTarget(target.name());
            if (client.isEmpty()) {
                return FetchResult.rejected(FetchResult.Status.ERROR, "request failed: no HTTP client configured");
            }
            URI uri = TargetRestClients.resolve(target.baseUrl(), relativePath);
            FetchResult result = client.get().get()
                    .uri(uri)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (!isText(response.getHeaders())) {
                            return FetchResult.ok(status, NON_TEXT_PLACEHOLDER, false);
                        }
                        BoundedBodyReader.Body body = BoundedBodyReader.read(response.getBody(), maxResponseBytes);
                        return FetchResult.ok(status, body.text(), body.truncated());
                    });
            LOGGER.debug("Fetched from target {}: status {}, {} chars{}", target.name(), result.httpStatus(),
                    result.body().length(), result.truncated() ? " (truncated)" : "");
            return result;
        }
        catch (RuntimeException exception) {
            String failure = TargetRestClients.rootCause(exception).getClass().getSimpleName();
            LOGGER.info("Fetch from target {} failed: {}", targetName, failure);
            return FetchResult.rejected(FetchResult.Status.ERROR, "request failed: " + failure);
        }
    }

    /**
     * Text means {@code text/*}, {@code application/json}, {@code application/*+json} or
     * {@code application/xml}. A missing content type is treated as text (the body is capped,
     * screened and wrapped as untrusted data anyway); an unparsable one as non-text.
     */
    private static boolean isText(HttpHeaders headers) {
        MediaType contentType;
        try {
            contentType = headers.getContentType();
        }
        catch (InvalidMediaTypeException exception) {
            return false;
        }
        if (contentType == null) {
            return true;
        }
        String type = contentType.getType().toLowerCase(Locale.ROOT);
        String subtype = contentType.getSubtype().toLowerCase(Locale.ROOT);
        return "text".equals(type)
                || ("application".equals(type)
                        && ("json".equals(subtype) || subtype.endsWith("+json") || "xml".equals(subtype)));
    }
}
