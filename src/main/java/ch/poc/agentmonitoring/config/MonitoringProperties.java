package ch.poc.agentmonitoring.config;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration of the monitoring agent, bound from the {@code monitoring.*} properties
 * ({@code application.yaml}, overridden by environment variables from the Kubernetes ConfigMap
 * and Secret).
 * <p>
 * This class belongs to the configuration layer: it is mapped to the domain model
 * ({@code MonitoredTargets}) by {@code MonitoringPropertiesMapper} and read directly by adapter
 * configurations for infrastructure settings (credentials, timeouts, mail sender...).
 *
 * @param pollInterval delay between the end of a cycle and the start of the next one
 * @param initialDelay delay before the first cycle after start-up
 * @param investigationCooldown minimum delay before the same anomaly (same fingerprint) of a
 *        target is sent again to the AI investigator
 * @param notificationCooldown minimum delay between two e-mails to the users of a target
 * @param maxInvestigationsPerHour maximum number of AI investigations started in any rolling hour,
 *        over all targets (cost guard); anomalies above the cap are reported without AI analysis
 * @param scheduler scheduler settings
 * @param http HTTP settings shared by the probe and the fetch tool
 * @param ai AI investigator settings
 * @param notifications e-mail notification settings
 * @param targets the monitored applications
 */
@Validated
@ConfigurationProperties("monitoring")
public record MonitoringProperties(
        @DefaultValue("PT5M") @NotNull Duration pollInterval,
        @DefaultValue("PT30S") @NotNull Duration initialDelay,
        @DefaultValue("PT30M") @NotNull Duration investigationCooldown,
        @DefaultValue("PT1H") @NotNull Duration notificationCooldown,
        @DefaultValue("20") @Positive int maxInvestigationsPerHour,
        @DefaultValue @Valid Scheduler scheduler,
        @DefaultValue @Valid Http http,
        @NotNull @Valid Ai ai,
        @NotNull @Valid Notifications notifications,
        @NotEmpty List<@Valid Target> targets) {

    /**
     * @param enabled whether the periodic monitoring cycle runs (disabled in integration tests,
     *        which call {@code MonitoringCycle.run()} directly)
     */
    public record Scheduler(@DefaultValue("true") boolean enabled) {
    }

    /**
     * @param maxResponseBytes maximum number of bytes read from a response body (probe and fetch
     *        tool); the rest is discarded
     */
    public record Http(@DefaultValue("16384") @Positive int maxResponseBytes) {
    }

    /**
     * @param guardrail the existing Amazon Bedrock guardrail
     * @param maxToolCalls maximum number of tool calls of one investigation (also wired to
     *        {@code spring.ai.tools.limits.max-total-tool-calls})
     */
    public record Ai(@NotNull @Valid Guardrail guardrail, @DefaultValue("10") @Positive int maxToolCalls) {

        /**
         * @param id guardrail identifier (id or ARN)
         * @param version guardrail version (a number, or {@code DRAFT})
         * @param applyToConverse whether the guardrail is also attached to every Converse call
         *        ({@code guardrailConfig}); tool results are always screened with ApplyGuardrail
         */
        public record Guardrail(
                @NotBlank String id,
                @NotBlank @Pattern(regexp = "[1-9][0-9]{0,7}|DRAFT") String version,
                @DefaultValue("true") boolean applyToConverse) {
        }
    }

    /**
     * @param from sender address of the e-mails
     * @param dryRun when {@code true}, e-mails are only logged, never sent
     * @param maxSubjectLength maximum subject length; longer subjects are truncated
     * @param maxBodyLength maximum body length (before the fixed footer); longer bodies are
     *        truncated
     */
    public record Notifications(
            @NotBlank @Email String from,
            @DefaultValue("false") boolean dryRun,
            @DefaultValue("150") @Positive int maxSubjectLength,
            @DefaultValue("4000") @Positive int maxBodyLength) {
    }

    /**
     * A monitored application.
     *
     * @param name unique identifier (lower-case letters, digits, dashes)
     * @param baseUrl base URL; never provided by the LLM
     * @param username HTTP Basic user name (from a Kubernetes Secret); blank means no
     *        authentication
     * @param password HTTP Basic password (from a Kubernetes Secret)
     * @param checkPaths relative paths probed at every cycle
     * @param allowedPaths relative path prefixes the AI agent may read; empty means the check
     *        paths
     * @param expectedStatus expected HTTP status of every check path
     * @param maxLatency maximum acceptable latency of a check path
     * @param expectedBodyContains optional text every check response body must contain
     * @param expectHealthUp whether check responses are actuator health documents that must
     *        report {@code UP}
     * @param usersEmails end users to warn; the only possible recipients for this target
     * @param connectTimeout HTTP connect timeout for this target
     * @param readTimeout HTTP read timeout for this target
     */
    public record Target(
            @NotBlank @Pattern(regexp = "[a-z0-9][a-z0-9-]{0,62}") String name,
            @NotNull URI baseUrl,
            @DefaultValue("") String username,
            @DefaultValue("") String password,
            @NotEmpty List<@NotBlank String> checkPaths,
            @DefaultValue List<@NotBlank String> allowedPaths,
            @DefaultValue("200") int expectedStatus,
            @DefaultValue("PT2S") @NotNull Duration maxLatency,
            @Nullable String expectedBodyContains,
            @DefaultValue("false") boolean expectHealthUp,
            @DefaultValue List<@NotBlank @Email String> usersEmails,
            @DefaultValue("PT2S") @NotNull Duration connectTimeout,
            @DefaultValue("PT5S") @NotNull Duration readTimeout) {

        /**
         * @return whether HTTP Basic credentials are configured
         */
        public boolean hasCredentials() {
            return !username.isBlank();
        }

        /**
         * Never prints the password.
         */
        @Override
        public String toString() {
            return "Target[name=" + name + ", baseUrl=" + baseUrl + ", username=" + username
                    + ", password=" + (password.isEmpty() ? "" : "******") + ", checkPaths=" + checkPaths
                    + ", allowedPaths=" + allowedPaths + ", expectedStatus=" + expectedStatus + ", maxLatency="
                    + maxLatency + ", expectedBodyContains=" + expectedBodyContains + ", expectHealthUp="
                    + expectHealthUp + ", usersEmails=" + usersEmails.size() + " address(es), connectTimeout="
                    + connectTimeout + ", readTimeout=" + readTimeout + "]";
        }
    }
}
