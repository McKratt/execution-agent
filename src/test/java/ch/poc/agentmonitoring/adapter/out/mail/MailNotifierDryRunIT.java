package ch.poc.agentmonitoring.adapter.out.mail;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.wiremock.spring.EnableWireMock;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetupTest;

import ch.poc.agentmonitoring.application.domain.model.Notification;
import ch.poc.agentmonitoring.application.domain.model.NotificationOutcome;
import ch.poc.agentmonitoring.application.domain.model.Severity;
import ch.poc.agentmonitoring.application.port.out.EndUserNotifier;

/**
 * Integration test of the dry-run mode of the e-mail notifier: nothing reaches the SMTP server,
 * but the cooldown still applies.
 */
@SpringBootTest(properties = "monitoring.notifications.dry-run=true")
@ActiveProfiles("it")
@EnableWireMock
class MailNotifierDryRunIT {

    @RegisterExtension
    static GreenMailExtension greenMail = new GreenMailExtension(ServerSetupTest.SMTP);

    @Autowired
    EndUserNotifier endUserNotifier;

    @Test
    void should_send_nothing_and_still_apply_cooldown_when_dry_run_is_enabled() {
        NotificationOutcome first = endUserNotifier.send(
                new Notification("shop", Severity.HIGH, "Checkout unavailable", "The checkout is unavailable."));
        NotificationOutcome second = endUserNotifier.send(
                new Notification("shop", Severity.HIGH, "Checkout unavailable", "The checkout is unavailable."));

        assertThat(first.status()).isEqualTo(NotificationOutcome.Status.DRY_RUN);
        assertThat(first.recipientCount()).isEqualTo(2);
        assertThat(first.sent()).isFalse();
        assertThat(second.status()).isEqualTo(NotificationOutcome.Status.SUPPRESSED_COOLDOWN);
        assertThat(greenMail.getReceivedMessages()).isEmpty();
    }
}
