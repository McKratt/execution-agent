package ch.poc.remediation.adapter.out.remediation;

import ch.poc.remediation.application.port.out.RemediationTarget;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * Creates the adapter of the third-party service and its token exchange. Both HTTP clients are built from the
 * injected, auto-configured {@code RestClient.Builder} (never {@code RestClient.create()}), with explicit connect
 * and read timeouts, redirects disabled and HTTP/1.1. The JDK HTTP client is chosen explicitly so that tests and
 * production use the same one whatever else is on the classpath. This class is the only one allowed to name
 * {@code java.net.http} (to set the protocol version, as Boot offers no property for it): see ArchitectureTest.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({IdpProperties.class, TargetProperties.class})
class RemediationRestAdapterConfiguration {

    @Bean
    RemediationTarget remediationTarget(RestClient.Builder builder, IdpProperties idp, TargetProperties target) {
        var exchangeClient = KeycloakTokenExchanger
            .prepare(noRedirects(builder.clone(), idp.connectTimeout(), idp.readTimeout()))
            .build();
        var exchanger = new KeycloakTokenExchanger(idp, exchangeClient);
        var targetClient = noRedirects(builder.clone(), target.connectTimeout(), target.readTimeout())
            .baseUrl(target.baseUrl())
            .build();
        return new RemediationRestAdapter(targetClient, exchanger);
    }

    private static RestClient.Builder noRedirects(RestClient.Builder builder, Duration connectTimeout,
            Duration readTimeout) {
        var settings = HttpClientSettings.defaults()
            .withRedirects(HttpRedirects.DONT_FOLLOW)
            .withTimeouts(connectTimeout, readTimeout);
        // HTTP/1.1 only. The JDK client otherwise tries an h2c upgrade of the cleartext connection, and a POST WITH A
        // BODY as first request on it fails with "Received RST_STREAM: Protocol error" (reproduced against Jetty in
        // FirstRequestWithBodyIT; seen in CI on scale_service). Over TLS this changes nothing important here.
        return builder.requestFactory(ClientHttpRequestFactoryBuilder.jdk()
            .withHttpClientCustomizer(client -> client.version(HttpClient.Version.HTTP_1_1))
            .build(settings));
    }
}
