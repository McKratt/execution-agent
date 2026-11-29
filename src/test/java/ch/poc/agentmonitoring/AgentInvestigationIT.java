package ch.poc.agentmonitoring;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.Address;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.bedrock.converse.BedrockChatOptions;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.wiremock.spring.EnableWireMock;
import org.wiremock.spring.InjectWireMock;

import ch.poc.agentmonitoring.application.domain.model.ContentSource;
import ch.poc.agentmonitoring.application.domain.model.IncidentReport;
import ch.poc.agentmonitoring.application.domain.model.InvestigationStatus;
import ch.poc.agentmonitoring.application.domain.model.ScreeningResult;
import ch.poc.agentmonitoring.application.port.in.MonitoringCycle;
import ch.poc.agentmonitoring.application.port.out.ContentScreener;
import ch.poc.agentmonitoring.application.port.out.IncidentReportPublisher;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Full use case: a monitoring cycle detects that the target is down, the AI investigator (scripted
 * {@link ChatModel}) reads a metric through {@code fetchFromTarget}, warns the end users through
 * {@code notifyEndUsers}, and returns a structured report. Only AWS is replaced: the HTTP
 * adapter talks to WireMock and the mail adapter to GreenMail.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@EnableWireMock
class AgentInvestigationIT {

    private static final String METRICS_PATH = "/actuator/metrics/http.server.requests";

    private static final String FINAL_ANSWER = """
            {"summary":"The shop is down: its health endpoint returns 503.",
             "probableCause":"A failing dependency makes the health check report DOWN.",
             "evidence":["/actuator/health returned 503 with status DOWN","5xx responses in http.server.requests"],
             "proposedFix":"Check the failing dependency and restart the service once it is available.",
             "severity":"CRITICAL",
             "confidence":0.6}""";

    @RegisterExtension
    static GreenMailExtension greenMail = new GreenMailExtension(ServerSetupTest.SMTP);

    @InjectWireMock
    WireMockServer wireMock;

    @MockitoBean
    ChatModel chatModel;

    @MockitoBean
    ContentScreener contentScreener;

    @MockitoSpyBean
    IncidentReportPublisher incidentReportPublisher;

    @Autowired
    MonitoringCycle monitoringCycle;

    @Test
    void should_investigate_notify_users_and_publish_completed_report_when_target_is_down() throws Exception {
        wireMock.stubFor(get(urlEqualTo("/actuator/health")).willReturn(aResponse()
                .withStatus(503)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"status\":\"DOWN\"}")));
        wireMock.stubFor(get(urlEqualTo(METRICS_PATH)).willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"name\":\"http.server.requests\",\"measurements\":[{\"statistic\":\"COUNT\",\"value\":42}]}")));
        when(contentScreener.screen(any(), any())).thenReturn(ScreeningResult.allow());
        // Must be a ToolCallingChatOptions, otherwise the ChatClient drops the tools.
        when(chatModel.getOptions()).thenReturn(BedrockChatOptions.builder().model("test").build());
        when(chatModel.call(any(Prompt.class))).thenReturn(
                toolCall("call-1", "fetchFromTarget",
                        "{\"targetName\":\"shop\",\"path\":\"" + METRICS_PATH + "\"}"),
                toolCall("call-2", "notifyEndUsers", """
                        {"targetName":"shop","severity":"CRITICAL","subject":"Shop unavailable",\
                        "message":"The shop is currently unavailable. Our team is working on it."}"""),
                new ChatResponse(List.of(new Generation(new AssistantMessage(FINAL_ANSWER)))));

        monitoringCycle.run();

        ArgumentCaptor<IncidentReport> reportCaptor = ArgumentCaptor.forClass(IncidentReport.class);
        verify(incidentReportPublisher).publish(reportCaptor.capture());
        IncidentReport report = reportCaptor.getValue();
        assertThat(report.status()).isEqualTo(InvestigationStatus.COMPLETED);
        assertThat(report.usersNotified()).isTrue();
        assertThat(report.targetName()).isEqualTo("shop");
        assertThat(report.summary()).contains("503");

        assertThat(greenMail.waitForIncomingEmail(5_000, 2)).isTrue();
        MimeMessage[] messages = greenMail.getReceivedMessages();
        assertThat(messages).hasSize(2);
        assertThat(Arrays.stream(messages).map(AgentInvestigationIT::recipients).toList())
                .containsExactlyInAnyOrder("user1@it.example.com", "user2@it.example.com");

        wireMock.verify(getRequestedFor(urlEqualTo(METRICS_PATH)).withHeader("Authorization", matching("Basic .+")));
        // The e-mail written by the model was screened as model output before being sent.
        verify(contentScreener).screen(any(), eq(ContentSource.MODEL_OUTPUT));

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, times(3)).call(promptCaptor.capture());
        String everythingSentToTheModel = promptCaptor.getAllValues().stream()
                .map(AgentInvestigationIT::describe)
                .collect(Collectors.joining("\n"));
        assertThat(everythingSentToTheModel)
                .contains("Target name: shop")
                .contains("<untrusted-data")
                .doesNotContain("user1@it.example.com")
                .doesNotContain("user2@it.example.com")
                .doesNotContain("it-secret");
    }

    private static ChatResponse toolCall(String id, String toolName, String arguments) {
        return new ChatResponse(List.of(new Generation(AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall(id, "function", toolName, arguments)))
                .build())));
    }

    private static String describe(Prompt prompt) {
        StringBuilder text = new StringBuilder();
        for (Message message : prompt.getInstructions()) {
            text.append(message.getText()).append('\n').append(message).append('\n');
        }
        return text.append(prompt.getOptions()).toString();
    }

    private static String recipients(MimeMessage message) {
        try {
            Address[] recipients = message.getAllRecipients();
            return Arrays.stream(recipients).map(Address::toString).collect(Collectors.joining(","));
        }
        catch (MessagingException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
