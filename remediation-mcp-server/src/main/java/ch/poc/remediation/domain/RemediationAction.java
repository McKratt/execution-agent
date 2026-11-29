package ch.poc.remediation.domain;

/**
 * A change requested on a service. The set is closed: the model cannot invent an action. The parameters are not
 * validated here, because an out-of-range value is an answer ({@code INVALID_INPUT}), not an exception: the
 * {@link RemediationPolicy} decides.
 */
public sealed interface RemediationAction {

    ActionKind kind();

    record Restart() implements RemediationAction {
        @Override
        public ActionKind kind() {
            return ActionKind.RESTART;
        }
    }

    record ClearCache() implements RemediationAction {
        @Override
        public ActionKind kind() {
            return ActionKind.CLEAR_CACHE;
        }
    }

    record Scale(int replicas) implements RemediationAction {
        @Override
        public ActionKind kind() {
            return ActionKind.SCALE;
        }
    }
}
