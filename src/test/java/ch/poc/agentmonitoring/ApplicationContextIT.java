package ch.poc.agentmonitoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;
import org.wiremock.spring.EnableWireMock;

import ch.poc.agentmonitoring.application.port.in.MonitoringCycle;
import ch.poc.agentmonitoring.application.port.out.EndUserNotifier;
import ch.poc.agentmonitoring.application.port.out.IncidentReportPublisher;
import ch.poc.agentmonitoring.application.port.out.TargetHttpClient;
import ch.poc.agentmonitoring.application.port.out.TargetProbe;

/**
 * Starts the whole application with the {@code it} profile (no AWS call is made at start-up)
 * and checks the operational endpoints used by Kubernetes and Prometheus.
 * {@code spring.test.metrics.export=true} keeps the Prometheus registry enabled even if Boot's
 * metrics test support is on the classpath (it disables exporters in tests by default).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.test.metrics.export=true")
@ActiveProfiles("it")
@EnableWireMock
class ApplicationContextIT {

    @LocalServerPort
    int port;

    @Autowired
    RestClient.Builder restClientBuilder;

    @Autowired
    ApplicationContext context;

    private RestClient restClient;

    @BeforeEach
    void setUp() {
        restClient = restClientBuilder.clone()
                .baseUrl("http://localhost:" + port)
                .requestFactory(ClientHttpRequestFactoryBuilder.jdk()
                        .withHttpClientCustomizer(builder -> builder.version(HttpClient.Version.HTTP_1_1))
                        .build())
                .build();
    }

    @Test
    void should_create_application_beans_when_context_starts() {
        assertThat(context.getBean(MonitoringCycle.class)).isNotNull();
        assertThat(context.getBean(TargetProbe.class)).isNotNull();
        assertThat(context.getBean(TargetHttpClient.class)).isNotNull();
        assertThat(context.getBean(EndUserNotifier.class)).isNotNull();
        assertThat(context.getBean(IncidentReportPublisher.class)).isNotNull();
        assertThat(context.containsBean("monitoringScheduler")).isFalse();
    }

    @Test
    void should_return_ok_when_liveness_probe_is_called() {
        ResponseEntity<String> response = restClient.get().uri("/actuator/health/liveness").retrieve()
                .toEntity(String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("UP");
    }

    @Test
    void should_return_ok_when_readiness_probe_is_called() {
        ResponseEntity<String> response = restClient.get().uri("/actuator/health/readiness").retrieve()
                .toEntity(String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("UP");
    }

    @Test
    void should_return_ok_when_prometheus_endpoint_is_called() {
        ResponseEntity<String> response = restClient.get().uri("/actuator/prometheus").retrieve()
                .toEntity(String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("jvm_");
    }
}
