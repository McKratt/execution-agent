package ch.poc.agentmonitoring.adapter.out.ai;

import java.time.Clock;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;

import ch.poc.agentmonitoring.application.port.out.ContentScreener;
import ch.poc.agentmonitoring.application.port.out.EndUserNotifier;
import ch.poc.agentmonitoring.application.port.out.IncidentInvestigator;
import ch.poc.agentmonitoring.application.port.out.TargetHttpClient;

/**
 * Creates the AI investigator, its tools and its {@link ChatClient}.
 * <p>
 * The chat client is built from the auto-configured {@link ChatClient.Builder} so that the
 * {@code spring.ai.tools.limits.*} settings apply; model, temperature and max tokens come from
 * {@code spring.ai.bedrock.converse.chat.*}. Tools are attached per request, never as defaults.
 */
@Configuration(proxyBeanMethods = false)
public class AiAdapterConfiguration {

    @Bean
    ChatClient incidentChatClient(ChatClient.Builder chatClientBuilder,
            @Value("classpath:prompts/investigation-system.st") Resource systemPrompt) {
        return chatClientBuilder.defaultSystem(systemPrompt).build();
    }

    @Bean
    TargetFetchTool targetFetchTool(TargetHttpClient targetHttpClient, ContentScreener contentScreener) {
        return new TargetFetchTool(targetHttpClient, contentScreener);
    }

    @Bean
    EndUserNotificationTool endUserNotificationTool(EndUserNotifier endUserNotifier,
            ContentScreener contentScreener) {
        return new EndUserNotificationTool(endUserNotifier, contentScreener);
    }

    @Bean
    IncidentInvestigator incidentInvestigator(ChatClient incidentChatClient, TargetFetchTool targetFetchTool,
            EndUserNotificationTool endUserNotificationTool, ContentScreener contentScreener, Clock clock) {
        return new BedrockIncidentInvestigator(incidentChatClient, targetFetchTool, endUserNotificationTool,
                new AnomalyPromptRenderer(contentScreener), clock);
    }
}
