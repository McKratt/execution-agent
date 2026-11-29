package ch.poc.remediation.adapter.out.remediation;

import ch.poc.remediation.application.port.out.ExecutionMode;
import ch.poc.remediation.application.port.out.RemediationOutcome;
import ch.poc.remediation.application.port.out.RemediationTarget;
import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.RemediationAction;
import ch.poc.remediation.domain.ServiceName;
import ch.poc.remediation.domain.ServiceState;
import ch.poc.remediation.domain.ServiceStatus;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.RestClient;

/**
 * Calls the third-party service on behalf of the caller. For each call it:
 * <ol>
 * <li>reads the incoming JWT of the current request from the security context (same thread: the MCP server is
 * SYNC) and checks that its {@code sub} is the caller's: the application never holds the token, and a mismatch or
 * an empty context fails closed;</li>
 * <li>exchanges it for a token of the target audience (RFC 8693): the token of the user is never sent to the
 * target;</li>
 * <li>sets the {@code Authorization} header itself, after checking that the exchanged token is not empty: no
 * interceptor can send an anonymous request in silence.</li>
 * </ol>
 * It never throws and never reports text from the target or from the identity provider.
 */
final class RemediationRestAdapter implements RemediationTarget {

    private static final Logger log = LoggerFactory.getLogger(RemediationRestAdapter.class);

    /** Shape of the status answered by the third-party service (owned by this adapter). */
    record StatusBody(String state, Integer replicas) {
    }

    /** Shape of the scale request expected by the third-party service. */
    record ScaleBody(int replicas) {
    }

    private final RestClient targetClient;
    private final KeycloakTokenExchanger tokenExchanger;

    RemediationRestAdapter(RestClient targetClient, KeycloakTokenExchanger tokenExchanger) {
        this.targetClient = targetClient;
        this.tokenExchanger = tokenExchanger;
    }

    @Override
    public RemediationOutcome fetchStatus(Caller caller, ServiceName service) {
        try {
            var token = downstreamToken(caller);
            if (token.isEmpty()) {
                return new RemediationOutcome.Unavailable();
            }
            var response = targetClient.get()
                .uri("/services/{name}/status", service.value())
                .headers(headers -> headers.setBearerAuth(token.get()))
                .retrieve()
                .toEntity(StatusBody.class);
            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                return new RemediationOutcome.Unavailable();
            }
            return toStatus(response.getBody());
        }
        catch (RuntimeException failure) {
            return unavailable(failure);
        }
    }

    @Override
    public RemediationOutcome execute(Caller caller, ServiceName service, RemediationAction action,
            ExecutionMode mode) {
        try {
            var token = downstreamToken(caller);
            if (token.isEmpty()) {
                return new RemediationOutcome.Unavailable();
            }
            if (mode == ExecutionMode.DRY_RUN) {
                // Identity and token exchange are proven; the call that changes the service is not made.
                return new RemediationOutcome.DryRunCompleted();
            }
            var request = targetClient.post()
                .uri(pathOf(action), service.value())
                .headers(headers -> headers.setBearerAuth(token.get()));
            if (action instanceof RemediationAction.Scale scale) {
                request = request.body(new ScaleBody(scale.replicas()));
            }
            // A redirect is not followed: it comes back as a non-2xx answer and is refused below.
            var response = request.retrieve().toBodilessEntity();
            return response.getStatusCode().is2xxSuccessful() ? new RemediationOutcome.Accepted()
                    : new RemediationOutcome.Unavailable();
        }
        catch (RuntimeException failure) {
            return unavailable(failure);
        }
    }

    private static String pathOf(RemediationAction action) {
        return switch (action) {
            case RemediationAction.Restart restart -> "/services/{name}/restart";
            case RemediationAction.ClearCache clearCache -> "/services/{name}/cache/clear";
            case RemediationAction.Scale scale -> "/services/{name}/scale";
        };
    }

    /**
     * The token of the target audience for the user of the current request, or empty (fail closed) when there is no
     * authenticated JWT, when it is not the caller's, or when the exchange failed.
     */
    private Optional<String> downstreamToken(Caller caller) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
            log.warn("No authenticated JWT in the security context: the target is not called");
            return Optional.empty();
        }
        Jwt incoming = jwtAuthentication.getToken();
        if (!caller.subject().equals(incoming.getSubject())) {
            log.warn("The JWT of the security context is not the caller's: the target is not called");
            return Optional.empty();
        }
        return tokenExchanger.exchange(incoming);
    }

    private static RemediationOutcome toStatus(StatusBody body) {
        if (body.replicas() == null || body.replicas() < 0) {
            return new RemediationOutcome.Unavailable();
        }
        return new RemediationOutcome.StatusRead(new ServiceStatus(stateOf(body.state()), body.replicas()));
    }

    /** Anything that is not one of the known states becomes UNKNOWN: the target's text is not passed on. */
    private static ServiceState stateOf(String raw) {
        if (raw == null) {
            return ServiceState.UNKNOWN;
        }
        return switch (raw) {
            case "RUNNING" -> ServiceState.RUNNING;
            case "DEGRADED" -> ServiceState.DEGRADED;
            case "STOPPED" -> ServiceState.STOPPED;
            default -> ServiceState.UNKNOWN;
        };
    }

    private static RemediationOutcome unavailable(RuntimeException failure) {
        // Class name only: messages of HTTP client exceptions can carry URLs and response bodies.
        log.warn("Call to the target service failed ({})", failure.getClass().getSimpleName());
        return new RemediationOutcome.Unavailable();
    }
}
