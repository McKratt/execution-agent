package ch.poc.remediation.adapter.out.remediation;

import ch.poc.remediation.application.port.out.RemediationTarget;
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
 * and read timeouts and redirects disabled. The JDK HTTP client is chosen explicitly so that tests and production
 * use the same one whatever else is on the classpath.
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
        return builder.requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(settings));
    }
}
