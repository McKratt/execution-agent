package ch.poc.remediation.application.port.in;

import ch.poc.remediation.domain.Caller;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Input of {@link ServiceStatusLookup}. The service name is raw input: the use case validates it. */
public record StatusQuery(Caller caller, @Nullable String service) {

    public StatusQuery {
        Objects.requireNonNull(caller, "caller must not be null");
    }
}
