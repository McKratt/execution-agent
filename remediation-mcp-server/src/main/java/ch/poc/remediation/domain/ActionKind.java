package ch.poc.remediation.domain;

/** What a caller asks for, without the parameters. */
public enum ActionKind {
    STATUS(false),
    CLEAR_CACHE(true),
    RESTART(true),
    SCALE(true);

    private final boolean mutating;

    ActionKind(boolean mutating) {
        this.mutating = mutating;
    }

    /** True when the action changes something on the target service. */
    public boolean isMutating() {
        return mutating;
    }
}
