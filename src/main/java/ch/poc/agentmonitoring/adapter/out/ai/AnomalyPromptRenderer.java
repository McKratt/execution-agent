package ch.poc.agentmonitoring.adapter.out.ai;

import java.util.Objects;
import java.util.regex.Pattern;

import ch.poc.agentmonitoring.application.domain.model.Anomaly;
import ch.poc.agentmonitoring.application.domain.model.ContentSource;
import ch.poc.agentmonitoring.application.domain.model.Finding;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTarget;
import ch.poc.agentmonitoring.application.domain.model.ProbeResult;
import ch.poc.agentmonitoring.application.domain.model.ScreeningResult;
import ch.poc.agentmonitoring.application.port.out.ContentScreener;

/**
 * Builds the plain-text user message that describes an anomaly to the model: target name,
 * allowed path prefixes, detection time, findings and probe results.
 * <p>
 * Body excerpts and transport error details are untrusted (an exception message may echo bytes
 * sent by the target): each one is cut, screened by the {@link ContentScreener} and included
 * wrapped as untrusted data only when the screening allows it. Only the exception type of a
 * transport error is shown as plain text. The message never contains credentials, recipient
 * addresses, the base URL or any other configuration value.
 */
final class AnomalyPromptRenderer {

    static final int MAX_EXCERPT_CHARACTERS = 2000;

    static final String EXCERPT_WITHHELD = "body excerpt withheld by content screening";

    static final String ERROR_DETAIL_WITHHELD = "transport error detail withheld by content screening";

    static final int MAX_ERROR_DETAIL_CHARACTERS = 300;

    /** Control, format and line/paragraph separator characters, removed from error details. */
    private static final Pattern UNPRINTABLE = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]+");

    static final String CLOSING_INSTRUCTION =
            "Investigate with the available tools if useful, then answer with the requested JSON.";

    private final ContentScreener contentScreener;

    AnomalyPromptRenderer(ContentScreener contentScreener) {
        this.contentScreener = Objects.requireNonNull(contentScreener, "contentScreener");
    }

    /**
     * @param target the target under investigation
     * @param anomaly the anomaly to describe
     * @return the user message, to be passed without template parameters
     */
    String render(MonitoredTarget target, Anomaly anomaly) {
        StringBuilder text = new StringBuilder(1024);
        text.append("An anomaly was detected by the deterministic checks on a monitored application.\n\n");
        text.append("Target name: ").append(target.name()).append('\n');
        text.append("Allowed path prefixes for fetchFromTarget:\n");
        for (String allowedPath : target.allowedPaths()) {
            text.append("- ").append(allowedPath).append('\n');
        }
        text.append("Detected at: ").append(anomaly.detectedAt()).append("\n\n");

        text.append("Findings:\n");
        for (Finding finding : anomaly.findings()) {
            text.append("- ").append(finding.type()).append(" on ").append(finding.path()).append(": ")
                    .append(finding.description()).append('\n');
        }

        text.append("\nProbe results:\n");
        for (ProbeResult result : anomaly.probeResults()) {
            text.append("- path ").append(result.path()).append(": ");
            if (result.reachable()) {
                text.append("HTTP ").append(result.statusCode());
            }
            else {
                text.append("no response (").append(result.transportErrorType()).append(')');
            }
            text.append(", latency ").append(result.latency().toMillis()).append(" ms\n");
            if (!result.reachable()) {
                appendErrorDetail(text, target.name(), result);
            }
            appendExcerpt(text, target.name(), result);
        }

        text.append('\n').append(CLOSING_INSTRUCTION);
        return text.toString();
    }

    private void appendExcerpt(StringBuilder text, String targetName, ProbeResult result) {
        String excerpt = result.bodyExcerpt();
        if (excerpt.isBlank()) {
            return;
        }
        if (excerpt.length() > MAX_EXCERPT_CHARACTERS) {
            excerpt = excerpt.substring(0, MAX_EXCERPT_CHARACTERS);
        }
        ScreeningResult screening = contentScreener.screen(excerpt, ContentSource.UNTRUSTED_INPUT);
        if (screening.isAllowed()) {
            text.append("  body excerpt:\n").append(UntrustedContent.wrap(targetName, result.path(), excerpt))
                    .append('\n');
        }
        else {
            text.append("  ").append(EXCERPT_WITHHELD).append('\n');
        }
    }

    private void appendErrorDetail(StringBuilder text, String targetName, ProbeResult result) {
        String detail = UNPRINTABLE.matcher(result.transportErrorDetail()).replaceAll(" ").strip();
        if (detail.isEmpty()) {
            return;
        }
        if (detail.length() > MAX_ERROR_DETAIL_CHARACTERS) {
            detail = detail.substring(0, MAX_ERROR_DETAIL_CHARACTERS);
        }
        ScreeningResult screening = contentScreener.screen(detail, ContentSource.UNTRUSTED_INPUT);
        if (screening.isAllowed()) {
            text.append("  transport error detail:\n").append(UntrustedContent.wrap(targetName, result.path(), detail))
                    .append('\n');
        }
        else {
            text.append("  ").append(ERROR_DETAIL_WITHHELD).append('\n');
        }
    }
}
