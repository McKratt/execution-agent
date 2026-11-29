package ch.poc.agentmonitoring.adapter.out.mail;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;

import ch.poc.agentmonitoring.application.domain.model.MonitoredTargets;
import ch.poc.agentmonitoring.application.port.out.EndUserNotifier;
import ch.poc.agentmonitoring.config.MonitoringProperties;

/**
 * Creates the e-mail {@link EndUserNotifier} on top of the auto-configured
 * {@link JavaMailSender} ({@code spring.mail.*}).
 */
@Configuration(proxyBeanMethods = false)
public class MailAdapterConfiguration {

    @Bean
    EndUserNotifier endUserNotifier(JavaMailSender mailSender, MonitoredTargets monitoredTargets,
            MonitoringProperties properties, Clock clock) {
        return new JavaMailEndUserNotifier(mailSender, monitoredTargets, properties.notifications(),
                properties.notificationCooldown(), clock);
    }
}
