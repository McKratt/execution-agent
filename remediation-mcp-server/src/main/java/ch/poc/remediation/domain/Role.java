package ch.poc.remediation.domain;

import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** What a user may be, as granted by the identity provider (client roles of the MCP server). */
public enum Role {
    VIEWER,
    OPERATOR;

    /** Reads the name of an identity provider role (case-insensitive); unknown names give no role. */
    public static Optional<Role> fromName(@Nullable String name) {
        if (name == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(name.strip().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException unknownRole) {
            return Optional.empty();
        }
    }
}
