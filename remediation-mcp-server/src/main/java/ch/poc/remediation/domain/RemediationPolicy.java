package ch.poc.remediation.domain;

/**
 * Who may do what. This is the single source of truth for authorization: an operator reads and writes, a viewer
 * only reads, a caller without role does nothing. It also bounds the replica count.
 */
public final class RemediationPolicy {

    private final int maxReplicas;

    public RemediationPolicy(int maxReplicas) {
        if (maxReplicas < 1) {
            throw new IllegalArgumentException("maxReplicas must be at least 1");
        }
        this.maxReplicas = maxReplicas;
    }

    public boolean permits(Caller caller, ActionKind action) {
        if (caller.roles().contains(Role.OPERATOR)) {
            return true;
        }
        return !action.isMutating() && caller.roles().contains(Role.VIEWER);
    }

    public boolean acceptsReplicas(int replicas) {
        return replicas >= 1 && replicas <= maxReplicas;
    }
}
