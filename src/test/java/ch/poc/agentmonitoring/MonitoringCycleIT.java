package ch.poc.agentmonitoring;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.wiremock.spring.EnableWireMock;
import org.wiremock.spring.InjectWireMock;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.BasicCredentials;

import ch.poc.agentmonitoring.application.domain.model.Anomaly;
import ch.poc.agentmonitoring.application.domain.model.AnomalyType;
import ch.poc.agentmonitoring.application.domain.model.IncidentReport;
import ch.poc.agentmonitoring.application.domain.model.InvestigationStatus;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTarget;
import ch.poc.agentmonitoring.application.domain.model.Severity;
import ch.poc.agentmonitoring.application.port.in.MonitoringCycle;
import ch.poc.agentmonitoring.application.port.out.IncidentInvestigator;
import ch.poc.agentmonitoring.application.port.out.IncidentReportPublisher;

/**
 * Integration test of the monitoring cycle with the real HTTP probe against WireMock and a
 * mocked {@link IncidentInvestigator} (no AI call): the investigator is called only for an
 * anomaly, the report is published, and the same anomaly is not investigated again within the
 * cooldown.
 */
@SpringBootTest
@ActiveProfiles("it")
@EnableWireMock
class MonitoringCycleIT {

    private static final String HEALTH = "/actuator/health";

    @InjectWireMock
    WireMockServer wireMock;

    @MockitoBean
    IncidentInvestigator incidentInvestigator;

    @MockitoSpyBean
    IncidentReportPublisher incidentReportPublisher;

    @Autowired
    MonitoringCycle monitoringCycle;

    @Test
    void should_not_call_investigator_when_target_is_healthy() {
        wireMock.stubFor(get(urlEqualTo(HEALTH)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody("{\"status\":\"UP\"}")));

        monitoringCycle.run();

        wireMock.verify(1, getRequestedFor(urlEqualTo(HEALTH))
                .withBasicAuth(new BasicCredentials("monitor", "it-secret")));
        verify(incidentInvestigator, never()).investigate(any(), any());
        verify(incidentReportPublisher, never()).publish(any());
    }

    @Test
    void should_investigate_once_and_publish_report_when_health_is_down_then_skip_within_cooldown() {
        wireMock.stubFor(get(urlEqualTo(HEALTH)).willReturn(aResponse().withStatus(503)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"status\":\"DOWN\",\"components\":{\"db\":{\"status\":\"DOWN\"}}}")));
        when(incidentInvestigator.investigate(any(), any())).thenAnswer(invocation -> {
            MonitoredTarget target = invocation.getArgument(0);
            Anomaly anomaly = invocation.getArgument(1);
            return new IncidentReport(target.name(), anomaly.detectedAt(), InvestigationStatus.COMPLETED,
                    "Database down", "Database connection pool exhausted", List.of("health db DOWN"),
                    "Restart the database", Severity.HIGH, 0.7, false, anomaly);
        });

        monitoringCycle.run();

        ArgumentCaptor<Anomaly> anomaly = ArgumentCaptor.forClass(Anomaly.class);
        verify(incidentInvestigator, times(1)).investigate(any(), anomaly.capture());
        assertThat(anomaly.getValue().targetName()).isEqualTo("shop");
        assertThat(anomaly.getValue().has(AnomalyType.UNEXPECTED_STATUS)).isTrue();
        assertThat(anomaly.getValue().has(AnomalyType.HEALTH_NOT_UP)).isTrue();
        ArgumentCaptor<IncidentReport> report = ArgumentCaptor.forClass(IncidentReport.class);
        verify(incidentReportPublisher, times(1)).publish(report.capture());
        assertThat(report.getValue().status()).isEqualTo(InvestigationStatus.COMPLETED);
        assertThat(report.getValue().targetName()).isEqualTo("shop");

        monitoringCycle.run();

        verify(incidentInvestigator, times(1)).investigate(any(), any());
        verify(incidentReportPublisher, times(1)).publish(any());
        wireMock.verify(2, getRequestedFor(urlEqualTo(HEALTH)));
    }
}
