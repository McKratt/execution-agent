package ch.poc.agentmonitoring.adapter.out.guardrail;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.ai.model.bedrock.autoconfigure.BedrockAwsConnectionProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.regions.providers.AwsRegionProvider;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;

import ch.poc.agentmonitoring.application.port.out.ContentScreener;
import ch.poc.agentmonitoring.config.MonitoringProperties;

/**
 * Creates the Amazon Bedrock runtime client shared by the Spring AI chat model and the content
 * screener, and the {@link ContentScreener} itself.
 * <p>
 * The client is built like Spring AI builds its own (same region, credentials and timeouts from
 * {@code spring.ai.bedrock.aws.*}), plus the {@link ConverseGuardrailInterceptor} when
 * {@code monitoring.ai.guardrail.apply-to-converse} is {@code true}. The auto-configured
 * {@code BedrockProxyChatModel} picks this bean up for its synchronous calls.
 */
@Configuration(proxyBeanMethods = false)
public class GuardrailAdapterConfiguration {

    @Bean
    BedrockRuntimeClient bedrockRuntimeClient(AwsCredentialsProvider credentialsProvider,
            AwsRegionProvider regionProvider, BedrockAwsConnectionProperties connection,
            MonitoringProperties properties) {
        MonitoringProperties.Ai.Guardrail guardrail = properties.ai().guardrail();
        ClientOverrideConfiguration.Builder override = ClientOverrideConfiguration.builder()
                .apiCallTimeout(connection.getTimeout());
        if (guardrail.applyToConverse()) {
            override.addExecutionInterceptor(new ConverseGuardrailInterceptor(guardrail.id(), guardrail.version()));
        }
        return BedrockRuntimeClient.builder()
                .region(regionProvider.getRegion())
                .credentialsProvider(credentialsProvider)
                .httpClientBuilder(ApacheHttpClient.builder()
                        .connectionTimeout(connection.getConnectionTimeout())
                        .socketTimeout(connection.getSocketTimeout())
                        .connectionAcquisitionTimeout(connection.getConnectionAcquisitionTimeout()))
                .overrideConfiguration(override.build())
                .build();
    }

    @Bean
    ContentScreener contentScreener(BedrockRuntimeClient bedrockRuntimeClient, MonitoringProperties properties,
            MeterRegistry meterRegistry) {
        MonitoringProperties.Ai.Guardrail guardrail = properties.ai().guardrail();
        return new BedrockGuardrailContentScreener(bedrockRuntimeClient, guardrail.id(), guardrail.version(),
                meterRegistry);
    }
}
