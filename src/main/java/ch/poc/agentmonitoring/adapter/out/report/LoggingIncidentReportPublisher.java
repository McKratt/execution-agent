package ch.poc.agentmonitoring.adapter.out.report;

import java.util.Locale;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import ch.poc.agentmonitoring.application.domain.model.IncidentReport;
import ch.poc.agentmonitoring.application.domain.model.Severity;
import ch.poc.agentmonitoring.application.port.out.IncidentReportPublisher;

/**
 * Publishes incident reports for operators as one structured log line (WARN, or ERROR for
 * {@link Severity#HIGH} and {@link Severity#CRITICAL}) and increments the
 * {@code monitoring.incidents} counter (tags {@code target}, {@code severity}, {@code status}).
 * <p>
 * Texts are truncated and flattened to a single line (no log injection). Recipient addresses,
 * fetched content and probe bodies are never logged. This class never throws.
 */
final class LoggingIncidentReportPublisher implements IncidentReportPublisher {

    static final String INCIDENTS_METRIC = "monitoring.incidents";

    private static final Logger LOGGER = LoggerFactory.getLogger(LoggingIncidentReportPublisher.class);

    private static final int MAX_TEXT_LENGTH = 500;

    private final MeterRegistry meterRegistry;

    LoggingIncidentReportPublisher(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    @Override
    public void publish(IncidentReport report) {
        try {
            String line = "Incident report: target={} status={} severity={} confidence={} usersNotified={} "
                    + "evidenceCount={} summary=\"{}\" probableCause=\"{}\" proposedFix=\"{}\"";
            Object[] arguments = { report.targetName(), report.status(), report.severity(),
                    String.format(Locale.ROOT, "%.2f", report.confidence()), report.usersNotified(),
                    report.evidence().size(), flatten(report.summary()), flatten(report.probableCause()),
                    flatten(report.proposedFix()) };
            if (report.severity() == Severity.HIGH || report.severity() == Severity.CRITICAL) {
                LOGGER.error(line, arguments);
            }
            else {
                LOGGER.warn(line, arguments);
            }
            Counter.builder(INCIDENTS_METRIC)
                    .description("Incident reports produced by the monitoring agent")
                    .tag("target", report.targetName())
                    .tag("severity", report.severity().name())
                    .tag("status", report.status().name())
                    .register(meterRegistry)
                    .increment();
        }
        catch (RuntimeException exception) {
            LOGGER.warn("Publishing the incident report of target {} failed: {}", report.targetName(),
                    exception.getClass().getSimpleName());
        }
    }

    private static String flatten(String text) {
        String singleLine = text.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]+", " ").replace('"', '\'').strip();
        return singleLine.length() <= MAX_TEXT_LENGTH ? singleLine : singleLine.substring(0, MAX_TEXT_LENGTH) + "...";
    }
}
