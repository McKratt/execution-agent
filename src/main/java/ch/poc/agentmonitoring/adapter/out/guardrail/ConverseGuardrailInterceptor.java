package ch.poc.agentmonitoring.adapter.out.guardrail;

import java.util.Objects;

import software.amazon.awssdk.core.SdkRequest;
import software.amazon.awssdk.core.interceptor.Context;
import software.amazon.awssdk.core.interceptor.ExecutionAttributes;
import software.amazon.awssdk.core.interceptor.ExecutionInterceptor;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseStreamRequest;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailConfiguration;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailStreamConfiguration;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailTrace;

/**
 * AWS SDK interceptor that attaches the configured Amazon Bedrock guardrail to every Converse
 * request, because Spring AI 2.1 has no guardrail option for the Bedrock Converse chat model.
 * <p>
 * A request that already carries a {@code guardrailConfig} is left unchanged, as is every other
 * kind of request (for instance {@code ApplyGuardrail}). The guardrail trace is disabled because
 * traces may contain unmasked sensitive values. {@code ConverseStream} requests are handled too
 * for completeness, although this POC does not stream and only registers the interceptor on the
 * synchronous client.
 */
final class ConverseGuardrailInterceptor implements ExecutionInterceptor {

    private final String guardrailId;

    private final String guardrailVersion;

    ConverseGuardrailInterceptor(String guardrailId, String guardrailVersion) {
        this.guardrailId = Objects.requireNonNull(guardrailId, "guardrailId");
        this.guardrailVersion = Objects.requireNonNull(guardrailVersion, "guardrailVersion");
    }

    @Override
    public SdkRequest modifyRequest(Context.ModifyRequest context, ExecutionAttributes executionAttributes) {
        SdkRequest request = context.request();
        if (request instanceof ConverseRequest converseRequest && converseRequest.guardrailConfig() == null) {
            return converseRequest.toBuilder()
                    .guardrailConfig(GuardrailConfiguration.builder()
                            .guardrailIdentifier(guardrailId)
                            .guardrailVersion(guardrailVersion)
                            .trace(GuardrailTrace.DISABLED)
                            .build())
                    .build();
        }
        if (request instanceof ConverseStreamRequest streamRequest && streamRequest.guardrailConfig() == null) {
            return streamRequest.toBuilder()
                    .guardrailConfig(GuardrailStreamConfiguration.builder()
                            .guardrailIdentifier(guardrailId)
                            .guardrailVersion(guardrailVersion)
                            .trace(GuardrailTrace.DISABLED)
                            .build())
                    .build();
        }
        return request;
    }
}
