package ch.poc.remediation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import org.junit.jupiter.api.Test;

class CallerTest {

    @Test
    void should_reject_the_caller_when_the_subject_is_blank() {
        assertThatThrownBy(() -> new Caller(" ", Set.of(Role.VIEWER), null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_copy_the_roles_when_the_caller_is_created() {
        // Arrange
        var roles = new java.util.HashSet<>(Set.of(Role.VIEWER));
        var caller = new Caller("alice", roles, "frontend", "jti-1");

        // Act
        roles.add(Role.OPERATOR);

        // Assert
        assertThat(caller.roles()).containsExactly(Role.VIEWER);
    }

    @Test
    void should_only_show_identifiers_when_the_caller_is_printed() {
        // Arrange
        var caller = new Caller("alice", Set.of(Role.OPERATOR), "frontend", "jti-1");

        // Act
        var text = caller.toString();

        // Assert
        assertThat(text).contains("alice", "OPERATOR", "frontend", "jti-1").doesNotContain("eyJ");
    }

    @Test
    void should_parse_the_role_when_the_keycloak_role_name_is_known() {
        assertThat(Role.fromName("operator")).contains(Role.OPERATOR);
        assertThat(Role.fromName("VIEWER")).contains(Role.VIEWER);
        assertThat(Role.fromName("admin")).isEmpty();
        assertThat(Role.fromName(null)).isEmpty();
    }
}
