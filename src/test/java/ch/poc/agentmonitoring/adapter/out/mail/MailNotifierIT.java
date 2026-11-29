package ch.poc.agentmonitoring.adapter.out.mail;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.internet.MimeMessage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.wiremock.spring.EnableWireMock;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetupTest;

import ch.poc.agentmonitoring.application.domain.model.Notification;
import ch.poc.agentmonitoring.application.domain.model.NotificationOutcome;
import ch.poc.agentmonitoring.application.domain.model.Severity;
import ch.poc.agentmonitoring.application.port.out.EndUserNotifier;

/**
 * Integration tests of the e-mail notifier against GreenMail (SMTP on localhost:3025, as in the
 * {@code it} profile). The context is recreated after each test because the notification
 * cooldown is in-memory state of the notifier. WireMock is enabled only because the {@code it}
 * profile resolves the target base URL from it.
 */
@SpringBootTest
@ActiveProfiles("it")
@EnableWireMock
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class MailNotifierIT {

    @RegisterExtension
    static GreenMailExtension greenMail = new GreenMailExtension(ServerSetupTest.SMTP);

    @Autowired
    EndUserNotifier endUserNotifier;

    @Test
    void should_send_one_message_per_configured_recipient_when_notification_is_valid() throws Exception {
        NotificationOutcome outcome = endUserNotifier.send(new Notification("shop", Severity.HIGH,
                "Checkout unavailable", "The checkout is currently unavailable.\nThe team is working on it."));

        assertThat(outcome.status()).isEqualTo(NotificationOutcome.Status.SENT);
        assertThat(outcome.recipientCount()).isEqualTo(2);
        assertThat(outcome.detail()).isEqualTo("delivered to 2 of 2 recipients");
        assertThat(outcome.detail()).doesNotContain("@");

        MimeMessage[] messages = greenMail.getReceivedMessages();
        assertThat(messages).hasSize(2);
        List<String> recipients = new ArrayList<>();
        for (MimeMessage message : messages) {
            Address[] all = message.getAllRecipients();
            assertThat(all).hasSize(1);
            recipients.add(all[0].toString());
            assertThat(message.getRecipients(Message.RecipientType.CC)).isNull();
            assertThat(message.getRecipients(Message.RecipientType.BCC)).isNull();
            assertThat(message.getFrom()[0].toString()).isEqualTo("monitoring-agent@it.example.com");
            assertThat(message.getContentType()).startsWith("text/plain");
            assertThat(message.getSubject()).isEqualTo("[HIGH] shop: Checkout unavailable");
            String body = message.getContent().toString().replace("\r\n", "\n");
            assertThat(body).startsWith("The checkout is currently unavailable.\nThe team is working on it.");
            assertThat(body).endsWith(JavaMailEndUserNotifier.FOOTER);
        }
        assertThat(recipients).containsExactlyInAnyOrder("user1@it.example.com", "user2@it.example.com");
    }

    @Test
    void should_sanitize_subject_and_ignore_injected_recipients_when_text_contains_header_injection()
            throws Exception {
        NotificationOutcome outcome = endUserNotifier.send(new Notification("shop", Severity.CRITICAL,
                "Outage\r\nBcc: attacker@evil.example.com", "Contact attacker@evil.example.com\r\nBcc: x@evil.example.com"));

        assertThat(outcome.status()).isEqualTo(NotificationOutcome.Status.SENT);
        MimeMessage[] messages = greenMail.getReceivedMessages();
        assertThat(messages).hasSize(2);
        List<String> recipients = new ArrayList<>();
        for (MimeMessage message : messages) {
            for (Address address : message.getAllRecipients()) {
                recipients.add(address.toString());
            }
            assertThat(message.getSubject()).isEqualTo("[CRITICAL] shop: OutageBcc: attacker@evil.example.com");
            assertThat(message.getHeader("Bcc")).isNull();
        }
        assertThat(recipients).containsExactlyInAnyOrder("user1@it.example.com", "user2@it.example.com");
    }

    @Test
    void should_truncate_subject_and_body_when_they_exceed_limits() throws Exception {
        NotificationOutcome outcome = endUserNotifier.send(
                new Notification("shop", Severity.MEDIUM, "s".repeat(500), "b".repeat(10_000)));

        assertThat(outcome.status()).isEqualTo(NotificationOutcome.Status.SENT);
        MimeMessage message = greenMail.getReceivedMessages()[0];
        assertThat(message.getSubject()).hasSize(150);
        String body = message.getContent().toString().replace("\r\n", "\n");
        assertThat(body).isEqualTo("b".repeat(4_000 - JavaMailEndUserNotifier.TRUNCATION_MARKER.length())
                + JavaMailEndUserNotifier.TRUNCATION_MARKER + JavaMailEndUserNotifier.FOOTER);
    }

    @Test
    void should_suppress_second_notification_when_within_cooldown() {
        NotificationOutcome first = endUserNotifier.send(
                new Notification("shop", Severity.HIGH, "Checkout unavailable", "The checkout is unavailable."));
        NotificationOutcome second = endUserNotifier.send(
                new Notification("shop", Severity.CRITICAL, "Still unavailable", "The checkout is still unavailable."));

        assertThat(first.status()).isEqualTo(NotificationOutcome.Status.SENT);
        assertThat(second.status()).isEqualTo(NotificationOutcome.Status.SUPPRESSED_COOLDOWN);
        assertThat(greenMail.getReceivedMessages()).hasSize(2);
    }

    @Test
    void should_reject_notification_when_target_is_unknown() {
        NotificationOutcome outcome = endUserNotifier.send(
                new Notification("unknown", Severity.HIGH, "Subject", "Message"));

        assertThat(outcome.status()).isEqualTo(NotificationOutcome.Status.REJECTED);
        assertThat(greenMail.getReceivedMessages()).isEmpty();
    }

    @Test
    void should_reject_notification_when_message_is_blank() {
        NotificationOutcome outcome = endUserNotifier.send(new Notification("shop", Severity.HIGH, "Subject", " \r\n "));

        assertThat(outcome.status()).isEqualTo(NotificationOutcome.Status.REJECTED);
        assertThat(greenMail.getReceivedMessages()).isEmpty();
    }
}
