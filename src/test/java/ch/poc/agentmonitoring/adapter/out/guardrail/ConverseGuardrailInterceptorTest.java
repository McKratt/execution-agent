package ch.poc.agentmonitoring.adapter.out.guardrail;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.SdkRequest;
import software.amazon.awssdk.core.interceptor.Context;
import software.amazon.awssdk.core.interceptor.ExecutionAttributes;
import software.amazon.awssdk.services.bedrockruntime.model.ApplyGuardrailRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseStreamRequest;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailConfiguration;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailContentSource;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailTrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests of {@link ConverseGuardrailInterceptor}.
 */
class ConverseGuardrailInterceptorTest {

    private final ConverseGuardrailInterceptor interceptor = new ConverseGuardrailInterceptor("gr-123", "7");

    @Test
    void should_add_guardrail_config_with_trace_disabled_when_request_is_converse() {
        ConverseRequest request = ConverseRequest.builder().modelId("model").build();

        SdkRequest modified = interceptor.modifyRequest(context(request), new ExecutionAttributes());

        assertThat(modified).isInstanceOf(ConverseRequest.class);
        ConverseRequest converseRequest = (ConverseRequest) modified;
        assertThat(converseRequest.modelId()).isEqualTo("model");
        assertThat(converseRequest.guardrailConfig().guardrailIdentifier()).isEqualTo("gr-123");
        assertThat(converseRequest.guardrailConfig().guardrailVersion()).isEqualTo("7");
        assertThat(converseRequest.guardrailConfig().trace()).isEqualTo(GuardrailTrace.DISABLED);
    }

    @Test
    void should_add_guardrail_config_when_request_is_converse_stream() {
        ConverseStreamRequest request = ConverseStreamRequest.builder().modelId("model").build();

        SdkRequest modified = interceptor.modifyRequest(context(request), new ExecutionAttributes());

        ConverseStreamRequest streamRequest = (ConverseStreamRequest) modified;
        assertThat(streamRequest.guardrailConfig().guardrailIdentifier()).isEqualTo("gr-123");
        assertThat(streamRequest.guardrailConfig().guardrailVersion()).isEqualTo("7");
        assertThat(streamRequest.guardrailConfig().trace()).isEqualTo(GuardrailTrace.DISABLED);
    }

    @Test
    void should_keep_existing_guardrail_config_when_request_already_has_one() {
        GuardrailConfiguration existing = GuardrailConfiguration.builder()
                .guardrailIdentifier("other")
                .guardrailVersion("DRAFT")
                .trace(GuardrailTrace.ENABLED)
                .build();
        ConverseRequest request = ConverseRequest.builder().modelId("model").guardrailConfig(existing).build();

        SdkRequest modified = interceptor.modifyRequest(context(request), new ExecutionAttributes());

        assertThat(modified).isSameAs(request);
    }

    @Test
    void should_leave_request_unchanged_when_request_is_not_converse() {
        ApplyGuardrailRequest request = ApplyGuardrailRequest.builder()
                .guardrailIdentifier("gr-123")
                .guardrailVersion("7")
                .source(GuardrailContentSource.INPUT)
                .build();

        SdkRequest modified = interceptor.modifyRequest(context(request), new ExecutionAttributes());

        assertThat(modified).isSameAs(request);
    }

    private static Context.ModifyRequest context(SdkRequest request) {
        Context.ModifyRequest context = mock(Context.ModifyRequest.class);
        when(context.request()).thenReturn(request);
        return context;
    }
}
