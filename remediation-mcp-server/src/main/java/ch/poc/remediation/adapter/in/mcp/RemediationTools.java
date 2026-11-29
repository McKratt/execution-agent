package ch.poc.remediation.adapter.in.mcp;

import ch.poc.remediation.application.port.in.Outcome;
import ch.poc.remediation.application.port.in.RemediationCommand;
import ch.poc.remediation.application.port.in.RemediationResult;
import ch.poc.remediation.application.port.in.ServiceRemediation;
import ch.poc.remediation.application.port.in.ServiceStatusLookup;
import ch.poc.remediation.application.port.in.StatusQuery;
import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.RemediationAction;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;

/**
 * The MCP tools. They carry no stereotype and are created by a {@code @Bean} method (the scanner of Spring AI looks
 * at bean definitions, so the declared type of that method must be this class).
 * <p>
 * Every tool does the same three things: it resolves the caller from the security context, calls one use case, and
 * answers with a closed {@link ToolResponse}. Any exception is caught: the framework would otherwise send its
 * message to the model. There is deliberately no dry-run parameter, no token parameter and no free-text parameter.
 */
class RemediationTools {

    private static final Logger log = LoggerFactory.getLogger(RemediationTools.class);

    private final ServiceStatusLookup statusLookup;
    private final ServiceRemediation remediation;
    private final CallerResolver callerResolver;

    RemediationTools(ServiceStatusLookup statusLookup, ServiceRemediation remediation, CallerResolver callerResolver) {
        this.statusLookup = statusLookup;
        this.remediation = remediation;
        this.callerResolver = callerResolver;
    }

    @McpTool(name = "get_service_status",
            description = "Read the state (RUNNING, DEGRADED, STOPPED or UNKNOWN) and the number of replicas of a managed service.",
            annotations = @McpTool.McpAnnotations(title = "Get service status", readOnlyHint = true,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    ToolResponse getServiceStatus(
            @McpToolParam(description = "Name of the service: lowercase letters, digits and dashes, 40 characters at most.") @Nullable String service) {
        return answer(caller -> statusLookup.statusOf(new StatusQuery(caller, service)));
    }

    @McpTool(name = "clear_service_cache",
            description = "Clear the cache of a managed service. Safe to repeat. Requires the operator role.",
            annotations = @McpTool.McpAnnotations(title = "Clear service cache", readOnlyHint = false,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    ToolResponse clearServiceCache(
            @McpToolParam(description = "Name of the service: lowercase letters, digits and dashes, 40 characters at most.") @Nullable String service) {
        return answer(caller -> remediation
            .remediate(new RemediationCommand(caller, service, new RemediationAction.ClearCache())));
    }

    @McpTool(name = "restart_service",
            description = "Restart a managed service. Disruptive: running requests may be lost. Requires the operator role.",
            annotations = @McpTool.McpAnnotations(title = "Restart service", readOnlyHint = false,
                    destructiveHint = true, idempotentHint = false, openWorldHint = false))
    ToolResponse restartService(
            @McpToolParam(description = "Name of the service: lowercase letters, digits and dashes, 40 characters at most.") @Nullable String service) {
        return answer(caller -> remediation
            .remediate(new RemediationCommand(caller, service, new RemediationAction.Restart())));
    }

    @McpTool(name = "scale_service",
            description = "Set the number of replicas of a managed service. Requires the operator role.",
            annotations = @McpTool.McpAnnotations(title = "Scale service", readOnlyHint = false,
                    destructiveHint = true, idempotentHint = true, openWorldHint = false))
    ToolResponse scaleService(
            @McpToolParam(description = "Name of the service: lowercase letters, digits and dashes, 40 characters at most.") @Nullable String service,
            @McpToolParam(description = "Wanted number of replicas, at least 1 and at most the configured maximum.") @Nullable Integer replicas) {
        // A missing number becomes 0, which the use case refuses as INVALID_INPUT after the usual checks.
        int wanted = replicas == null ? 0 : replicas;
        return answer(caller -> remediation
            .remediate(new RemediationCommand(caller, service, new RemediationAction.Scale(wanted))));
    }

    private ToolResponse answer(Function<Caller, RemediationResult> useCase) {
        try {
            var caller = callerResolver.current();
            if (caller.isEmpty()) {
                return ToolResponse.from(RemediationResult.of(Outcome.DENIED));
            }
            return ToolResponse.from(useCase.apply(caller.get()));
        }
        catch (Exception failure) {
            // Class name only: the message of an exception is never sent to the model, nor logged with the input.
            log.error("Tool failed ({})", failure.getClass().getSimpleName());
            return ToolResponse.failure();
        }
    }
}
