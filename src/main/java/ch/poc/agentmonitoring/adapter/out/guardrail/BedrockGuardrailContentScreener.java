package ch.poc.agentmonitoring.adapter.out.guardrail;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.ApplyGuardrailRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ApplyGuardrailResponse;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailAction;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailContentSource;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailTextBlock;

import ch.poc.agentmonitoring.application.domain.model.ContentSource;
import ch.poc.agentmonitoring.application.domain.model.ScreeningResult;
import ch.poc.agentmonitoring.application.port.out.ContentScreener;

/**
 * {@link ContentScreener} backed by the Amazon Bedrock {@code ApplyGuardrail} API: untrusted
 * content is evaluated with source {@code INPUT} (so that the prompt-attack filter applies) before
 * it is shown to the LLM, and text written by the LLM (end-user e-mails) with source
 * {@code OUTPUT} (output content and sensitive-information filters) before it leaves the system.
 * <p>
 * Fails closed: any guardrail action other than {@code NONE} blocks the content, and any error
 * (access denied, throttling, timeout...) makes it unavailable, which callers treat as blocked.
 * The content is never logged.
 */
final class BedrockGuardrailContentScreener implements ContentScreener {

    static final String METRIC_NAME = "monitoring.guardrail.screenings";

    private static final Logger LOG = LoggerFactory.getLogger(BedrockGuardrailContentScreener.class);

    private static final int MAX_REASON_LENGTH = 200;

    private final BedrockRuntimeClient bedrockRuntimeClient;

    private final String guardrailId;

    private final String guardrailVersion;

    private final Map<ContentSource, Counters> counters = new EnumMap<>(ContentSource.class);

    BedrockGuardrailContentScreener(BedrockRuntimeClient bedrockRuntimeClient, String guardrailId,
            String guardrailVersion, MeterRegistry meterRegistry) {
        this.bedrockRuntimeClient = Objects.requireNonNull(bedrockRuntimeClient, "bedrockRuntimeClient");
        this.guardrailId = Objects.requireNonNull(guardrailId, "guardrailId");
        this.guardrailVersion = Objects.requireNonNull(guardrailVersion, "guardrailVersion");
        for (ContentSource source : ContentSource.values()) {
            counters.put(source, new Counters(counter(meterRegistry, "allowed", source),
                    counter(meterRegistry, "blocked", source), counter(meterRegistry, "unavailable", source)));
        }
    }

    @Override
    public ScreeningResult screen(String content, ContentSource source) {
        if (content == null || content.isBlank()) {
            return ScreeningResult.allow();
        }
        if (source == null) {
            // Programming error: fail closed rather than guess the policy.
            return ScreeningResult.unavailable("no content source");
        }
        Counters sourceCounters = counters.get(source);
        try {
            ApplyGuardrailResponse response = bedrockRuntimeClient.applyGuardrail(ApplyGuardrailRequest.builder()
                    .guardrailIdentifier(guardrailId)
                    .guardrailVersion(guardrailVersion)
                    .source(guardrailSource(source))
                    .content(GuardrailContentBlock.fromText(GuardrailTextBlock.builder().text(content).build()))
                    .build());
            if (response.action() == GuardrailAction.NONE) {
                sourceCounters.allowed().increment();
                return ScreeningResult.allow();
            }
            sourceCounters.blocked().increment();
            LOG.info("Guardrail screening blocked content (source={}, action={}, length={})", source,
                    response.actionAsString(), content.length());
            return ScreeningResult.block(blockDetail(response.actionReason()));
        }
        catch (RuntimeException exception) {
            // SdkException (service and client errors) and anything unexpected: fail closed.
            sourceCounters.unavailable().increment();
            LOG.warn("Guardrail screening unavailable (source={}): {}", source, exception.getClass().getSimpleName());
            return ScreeningResult.unavailable(exception.getClass().getSimpleName());
        }
    }

    private static GuardrailContentSource guardrailSource(ContentSource source) {
        return switch (source) {
            case UNTRUSTED_INPUT -> GuardrailContentSource.INPUT;
            case MODEL_OUTPUT -> GuardrailContentSource.OUTPUT;
        };
    }

    private static String blockDetail(String actionReason) {
        if (actionReason == null || actionReason.isBlank()) {
            return "guardrail intervened";
        }
        String reason = actionReason.strip();
        if (reason.length() > MAX_REASON_LENGTH) {
            reason = reason.substring(0, MAX_REASON_LENGTH);
        }
        return "guardrail intervened: " + reason;
    }

    private static Counter counter(MeterRegistry meterRegistry, String verdict, ContentSource source) {
        return Counter.builder(METRIC_NAME)
                .description("Screenings of content with the Bedrock guardrail (ApplyGuardrail)")
                .tag("verdict", verdict)
                .tag("source", sourceTag(source))
                .register(meterRegistry);
    }

    /**
     * @return the {@code source} tag value: {@code input} or {@code output}
     */
    static String sourceTag(ContentSource source) {
        return source == ContentSource.MODEL_OUTPUT ? "output" : "input";
    }

    /** The three verdict counters of one content source. */
    private record Counters(Counter allowed, Counter blocked, Counter unavailable) {
    }
}
