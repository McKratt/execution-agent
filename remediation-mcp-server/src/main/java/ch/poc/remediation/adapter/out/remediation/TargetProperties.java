package ch.poc.remediation.adapter.out.remediation;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.StringUtils;

/**
 * Where the third-party service lives.
 *
 * @param baseUrl base URL of the service (the paths are fixed by the adapter, never built from model input)
 */
@ConfigurationProperties("remediation.target")
record TargetProperties(String baseUrl, @DefaultValue("2s") Duration connectTimeout,
        @DefaultValue("5s") Duration readTimeout) {

    TargetProperties {
        if (!StringUtils.hasText(baseUrl) || !URI.create(baseUrl).isAbsolute()) {
            throw new IllegalArgumentException("remediation.target.base-url must be an absolute URL");
        }
        IdpProperties.requirePositive(connectTimeout, "remediation.target.connect-timeout");
        IdpProperties.requirePositive(readTimeout, "remediation.target.read-timeout");
    }
}
