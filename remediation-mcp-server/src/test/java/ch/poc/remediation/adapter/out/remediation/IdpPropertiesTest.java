package ch.poc.remediation.adapter.out.remediation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class IdpPropertiesTest {

    private static final Duration SECONDS = Duration.ofSeconds(2);

    @Test
    void should_refuse_to_start_when_the_client_secret_is_missing() {
        assertThatThrownBy(() -> new IdpProperties("http://idp/token", "client", " ", "aud", SECONDS, SECONDS))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("client-secret");
    }

    @Test
    void should_refuse_a_token_uri_that_is_not_absolute() {
        assertThatThrownBy(() -> new IdpProperties("/token", "client", "secret", "aud", SECONDS, SECONDS))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_refuse_a_zero_timeout() {
        assertThatThrownBy(() -> new IdpProperties("http://idp/token", "client", "secret", "aud", Duration.ZERO, SECONDS))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_hide_the_secret_when_the_properties_are_printed() {
        // Arrange
        var properties = new IdpProperties("http://idp/token", "client", "very-secret-value", "aud", SECONDS, SECONDS);

        // Act + Assert
        assertThat(properties.toString()).doesNotContain("very-secret-value").contains("clientId=client");
    }

    @Test
    void should_refuse_a_target_without_absolute_base_url() {
        assertThatThrownBy(() -> new TargetProperties("", SECONDS, SECONDS)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TargetProperties("shop", SECONDS, SECONDS))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
