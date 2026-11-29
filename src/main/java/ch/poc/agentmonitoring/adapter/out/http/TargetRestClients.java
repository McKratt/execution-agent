package ch.poc.agentmonitoring.adapter.out.http;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.support.BasicAuthenticationInterceptor;
import org.springframework.web.client.RestClient;

import ch.poc.agentmonitoring.config.MonitoringProperties;

/**
 * One {@link RestClient} per configured target, built from the auto-configured
 * {@link RestClient.Builder}: JDK HTTP client forced to HTTP/1.1, per-target connect/read
 * timeouts, redirects never followed, and HTTP Basic credentials from configuration when set.
 * <p>
 * The clients have no base URL: callers build an absolute URI with {@link #resolve(URI, String)}
 * from the configured base URL and a relative path that was validated beforehand, so the
 * credentials are only ever sent to the configured base URL. This is the only class that reads
 * {@link MonitoringProperties.Target} credentials and timeouts.
 */
final class TargetRestClients {

    static final String ACCEPT_HEADER_VALUE = "application/json, text/plain;q=0.9, */*;q=0.1";

    private final Map<String, RestClient> clients;

    TargetRestClients(RestClient.Builder restClientBuilder, MonitoringProperties properties) {
        Map<String, RestClient> byName = new LinkedHashMap<>();
        for (MonitoringProperties.Target target : properties.targets()) {
            byName.put(target.name(), build(restClientBuilder, target));
        }
        this.clients = Map.copyOf(byName);
    }

    private static RestClient build(RestClient.Builder restClientBuilder, MonitoringProperties.Target target) {
        ClientHttpRequestFactory requestFactory = ClientHttpRequestFactoryBuilder.jdk()
                .withHttpClientCustomizer(builder -> builder.version(HttpClient.Version.HTTP_1_1))
                .build(HttpClientSettings.defaults()
                        .withTimeouts(target.connectTimeout(), target.readTimeout())
                        .withRedirects(HttpRedirects.DONT_FOLLOW));
        RestClient.Builder builder = restClientBuilder.clone()
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.ACCEPT, ACCEPT_HEADER_VALUE);
        if (target.hasCredentials()) {
            builder.requestInterceptor(
                    new BasicAuthenticationInterceptor(target.username(), target.password(), StandardCharsets.UTF_8));
        }
        return builder.build();
    }

    /**
     * @param targetName a target name
     * @return the client of this target, if it is configured
     */
    Optional<RestClient> forTarget(String targetName) {
        return targetName == null ? Optional.empty() : Optional.ofNullable(clients.get(targetName));
    }

    /**
     * Builds the absolute request URI. The caller must have validated {@code relativePath} (a
     * configured check path or a path accepted by {@code MonitoredTarget.isPathAllowed}).
     *
     * @param baseUrl the configured base URL
     * @param relativePath a relative path starting with a single {@code /}
     * @return the base URL (without trailing slash) followed by the relative path
     * @throws IllegalArgumentException when the path is not relative or the URI is invalid
     */
    static URI resolve(URI baseUrl, String relativePath) {
        if (relativePath == null || !relativePath.startsWith("/") || relativePath.startsWith("//")) {
            throw new IllegalArgumentException("path must be relative");
        }
        String base = baseUrl.toString();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        URI uri = URI.create(base + relativePath);
        if (!Objects.equals(uri.getScheme(), baseUrl.getScheme())
                || !Objects.equals(uri.getRawAuthority(), baseUrl.getRawAuthority())) {
            throw new IllegalArgumentException("path must not change the scheme or the host");
        }
        return uri;
    }

    /**
     * Innermost cause of a failure. {@code ResourceAccessException} messages repeat the request
     * URI; the root cause ({@code HttpTimeoutException}, {@code ConnectException}...) is shorter
     * and more useful.
     *
     * @param failure a failure
     * @return its innermost cause, or {@code failure} itself
     */
    static Throwable rootCause(Throwable failure) {
        Throwable root = failure;
        int depth = 0;
        while (root.getCause() != null && root.getCause() != root && depth++ < 16) {
            root = root.getCause();
        }
        return root;
    }
}
