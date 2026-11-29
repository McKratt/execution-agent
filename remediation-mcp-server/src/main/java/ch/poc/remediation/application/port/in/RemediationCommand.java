package ch.poc.remediation.application.port.in;

import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.RemediationAction;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Input of {@link ServiceRemediation}. The service name is raw input: the use case validates it. */
public record RemediationCommand(Caller caller, @Nullable String service, RemediationAction action) {

    public RemediationCommand {
        Objects.requireNonNull(caller, "caller must not be null");
        Objects.requireNonNull(action, "action must not be null");
    }
}
