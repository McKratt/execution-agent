package ch.poc.agentmonitoring.application.domain.model;

import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * An application watched by the agent.
 * <p>
 * Credentials are deliberately NOT part of the domain model: they stay in the HTTP adapter
 * configuration. Recipient e-mail addresses are part of the model because they are a policy
 * (who may be warned), but they must never be sent to the LLM.
 *
 * @param name unique, stable identifier of the target (lower-case, digits and dashes)
 * @param baseUrl base URL of the target, from configuration only
 * @param checkPaths relative paths probed deterministically at every cycle
 * @param allowedPaths relative path prefixes the AI agent may read through the fetch tool;
 *        when empty, the check paths are used as the allowlist
 * @param checkPolicy rules that decide whether a probe result is an anomaly
 * @param recipientEmails end users to warn for this target (never chosen by the LLM)
 */
public record MonitoredTarget(
        String name,
        URI baseUrl,
        List<String> checkPaths,
        List<String> allowedPaths,
        CheckPolicy checkPolicy,
        List<String> recipientEmails) {

    /** Maximum length of a relative path accepted by {@link #isPathAllowed(String)}. */
    public static final int MAX_PATH_LENGTH = 512;

    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,62}");

    private static final Pattern SAFE_PATH = Pattern.compile("/[A-Za-z0-9._~\\-/]*");

    private static final Pattern SAFE_QUERY = Pattern.compile("[A-Za-z0-9._~\\-=&:,]*");

    public MonitoredTarget {
        Objects.requireNonNull(name, "name");
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid target name: " + name);
        }
        Objects.requireNonNull(baseUrl, "baseUrl");
        if (!baseUrl.isAbsolute() || !("http".equals(baseUrl.getScheme()) || "https".equals(baseUrl.getScheme()))) {
            throw new IllegalArgumentException("baseUrl must be an absolute http(s) URL for target " + name);
        }
        Objects.requireNonNull(checkPolicy, "checkPolicy");
        checkPaths = List.copyOf(checkPaths);
        if (checkPaths.isEmpty()) {
            throw new IllegalArgumentException("At least one check path is required for target " + name);
        }
        for (String path : checkPaths) {
            if (path == null || !path.startsWith("/") || path.contains("//")) {
                throw new IllegalArgumentException(
                        "Check paths must be relative, start with '/' and contain no '//': " + path);
            }
        }
        allowedPaths = List.copyOf(allowedPaths.isEmpty() ? checkPaths : allowedPaths);
        recipientEmails = List.copyOf(recipientEmails);
    }

    /**
     * Whether the AI agent may read {@code relativePath} on this target.
     * <p>
     * The path must be relative to the base URL (start with a single {@code /}), must not
     * contain {@code //} anywhere, traversal, encoding, scheme, user-info or fragment tricks, and its path part must
     * be equal to an allowed prefix or be below it on a segment boundary
     * ({@code /actuator/health} allows {@code /actuator/health/db} but not
     * {@code /actuator/healthz}). A simple query string is accepted.
     *
     * @param relativePath the path requested by the agent, may be {@code null}
     * @return {@code true} if the path may be fetched
     */
    public boolean isPathAllowed(String relativePath) {
        if (relativePath == null || relativePath.isEmpty() || relativePath.length() > MAX_PATH_LENGTH) {
            return false;
        }
        String path = relativePath;
        String query = "";
        int queryStart = relativePath.indexOf('?');
        if (queryStart >= 0) {
            path = relativePath.substring(0, queryStart);
            query = relativePath.substring(queryStart + 1);
        }
        if (!SAFE_PATH.matcher(path).matches() || !SAFE_QUERY.matcher(query).matches()) {
            return false;
        }
        // "//" anywhere: a leading one would make the path protocol-relative (another host), an
        // inner one an empty segment that servers and proxies normalise differently.
        if (path.contains("//") || path.contains("/../") || path.endsWith("/..") || path.contains("/./")
                || path.endsWith("/.")) {
            return false;
        }
        for (String prefix : allowedPaths) {
            String normalizedPrefix = prefix.endsWith("/") && prefix.length() > 1
                    ? prefix.substring(0, prefix.length() - 1)
                    : prefix;
            if (path.equals(normalizedPrefix) || "/".equals(normalizedPrefix)
                    || path.startsWith(normalizedPrefix + "/")) {
                return true;
            }
        }
        return false;
    }
}
