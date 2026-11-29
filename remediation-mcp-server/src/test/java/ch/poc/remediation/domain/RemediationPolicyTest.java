package ch.poc.remediation.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;

class RemediationPolicyTest {

    private final RemediationPolicy policy = new RemediationPolicy(10);

    private static Caller caller(Role... roles) {
        return new Caller("sub-1", Set.of(roles), null, null);
    }

    @ParameterizedTest
    @EnumSource(ActionKind.class)
    void should_allow_every_action_when_the_caller_is_an_operator(ActionKind kind) {
        assertThat(policy.permits(caller(Role.OPERATOR), kind)).isTrue();
    }

    @Test
    void should_allow_only_the_status_when_the_caller_is_a_viewer() {
        assertThat(policy.permits(caller(Role.VIEWER), ActionKind.STATUS)).isTrue();
        assertThat(policy.permits(caller(Role.VIEWER), ActionKind.CLEAR_CACHE)).isFalse();
        assertThat(policy.permits(caller(Role.VIEWER), ActionKind.RESTART)).isFalse();
        assertThat(policy.permits(caller(Role.VIEWER), ActionKind.SCALE)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(ActionKind.class)
    void should_deny_every_action_when_the_caller_has_no_role(ActionKind kind) {
        assertThat(policy.permits(caller(), kind)).isFalse();
    }

    @Test
    void should_accept_the_replica_count_only_between_one_and_the_maximum() {
        assertThat(policy.acceptsReplicas(0)).isFalse();
        assertThat(policy.acceptsReplicas(-3)).isFalse();
        assertThat(policy.acceptsReplicas(1)).isTrue();
        assertThat(policy.acceptsReplicas(10)).isTrue();
        assertThat(policy.acceptsReplicas(11)).isFalse();
        assertThat(policy.acceptsReplicas(Integer.MAX_VALUE)).isFalse();
    }

    @Test
    void should_know_which_actions_change_something() {
        assertThat(ActionKind.STATUS.isMutating()).isFalse();
        assertThat(ActionKind.CLEAR_CACHE.isMutating()).isTrue();
        assertThat(ActionKind.RESTART.isMutating()).isTrue();
        assertThat(ActionKind.SCALE.isMutating()).isTrue();
    }
}
