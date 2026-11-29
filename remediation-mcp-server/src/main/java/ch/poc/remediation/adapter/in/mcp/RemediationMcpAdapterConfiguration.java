package ch.poc.remediation.adapter.in.mcp;

import ch.poc.remediation.application.port.in.ServiceRemediation;
import ch.poc.remediation.application.port.in.ServiceStatusLookup;
import java.time.Duration;
import org.springframework.ai.mcp.customizer.McpServerCustomizer;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStreamableServerTransportProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class RemediationMcpAdapterConfiguration {

    /** Abandoned sessions are dropped after this delay, and their number is capped. */
    static final Duration SESSION_IDLE_TIMEOUT = Duration.ofMinutes(15);

    static final long MAX_SESSIONS = 1_000;

    /** The declared type must be the concrete class: with {@code Object} the tools would not be found. */
    @Bean
    RemediationTools remediationTools(ServiceStatusLookup statusLookup, ServiceRemediation remediation) {
        return new RemediationTools(statusLookup, remediation, new CallerResolver());
    }

    /**
     * Only used by the STREAMABLE fallback ({@code REMEDIATION_MCP_PROTOCOL=STREAMABLE}); the default MODERN protocol has
     * no session, so there is nothing to limit and Spring AI ignores this customizer.
     * <p>
     * Streamable HTTP keeps its sessions in memory. The identity is not bound to the session (each request is
     * authenticated by its own token), the session is only a delivery channel; idle ones are evicted.
     */
    @Bean
    McpServerCustomizer<WebMvcStreamableServerTransportProvider.Builder> sessionLimits() {
        return builder -> builder.sessionIdleTimeout(SESSION_IDLE_TIMEOUT).maxSessions(MAX_SESSIONS);
    }
}
