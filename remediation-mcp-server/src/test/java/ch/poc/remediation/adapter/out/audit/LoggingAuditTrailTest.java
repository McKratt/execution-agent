package ch.poc.remediation.adapter.out.audit;

import static org.assertj.core.api.Assertions.assertThat;

import ch.poc.remediation.application.port.in.Outcome;
import ch.poc.remediation.application.port.out.AuditEvent;
import ch.poc.remediation.application.port.out.FailureReason;
import ch.poc.remediation.domain.ActionKind;
import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.Role;
import ch.poc.remediation.domain.ServiceName;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class LoggingAuditTrailTest {

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(LoggingAuditTrail.LOGGER_NAME);

    @BeforeEach
    void capture() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void release() {
        logger.detachAppender(appender);
    }

    @Test
    void should_write_one_line_with_who_what_and_decision_when_an_event_is_recorded() {
        // Arrange
        var caller = new Caller("alice", Set.of(Role.OPERATOR), "frontend", "jti-1");
        var event = new AuditEvent(Instant.parse("2026-11-29T10:00:00Z"), caller, ActionKind.SCALE,
                new ServiceName("shop-api"), 4, Outcome.DRY_RUN, AuditEvent.Downstream.DRY_RUN);

        // Act
        new LoggingAuditTrail().record(event);

        // Assert
        assertThat(appender.list).singleElement().satisfies(line -> assertThat(line.getFormattedMessage())
            .isEqualTo("audit at=2026-11-29T10:00:00Z sub=alice azp=frontend jti=jti-1 action=SCALE "
                    + "service=shop-api replicas=4 decision=DRY_RUN downstream=DRY_RUN reason=- httpStatus=-"));
    }

    @Test
    void should_write_the_closed_reason_and_the_http_status_when_the_target_was_unavailable() {
        // Arrange
        var caller = new Caller("alice", Set.of(Role.OPERATOR), "frontend", "jti-1");
        var event = new AuditEvent(Instant.parse("2026-11-29T10:00:00Z"), caller, ActionKind.RESTART,
                new ServiceName("shop-api"), null, Outcome.UPSTREAM_UNAVAILABLE, AuditEvent.Downstream.UNAVAILABLE,
                FailureReason.TOKEN_EXCHANGE_REFUSED, 403);

        // Act
        new LoggingAuditTrail().record(event);

        // Assert
        assertThat(appender.list.getFirst().getFormattedMessage())
            .endsWith("decision=UPSTREAM_UNAVAILABLE downstream=UNAVAILABLE reason=TOKEN_EXCHANGE_REFUSED httpStatus=403");
    }

    @Test
    void should_not_let_a_claim_forge_a_second_line_when_it_holds_control_characters() {
        // Arrange
        var caller = new Caller("alice\naudit at=fake decision=DONE", Set.of(), "front end\"", null);
        var event = new AuditEvent(Instant.parse("2026-11-29T10:00:00Z"), caller, ActionKind.STATUS, null, null,
                Outcome.DENIED, AuditEvent.Downstream.NOT_CALLED);

        // Act
        new LoggingAuditTrail().record(event);

        // Assert
        var message = appender.list.getFirst().getFormattedMessage();
        assertThat(message).doesNotContain("\n").doesNotContain("\"");
        assertThat(message).contains("sub=alice_audit_at_fake_decision_DONE", "azp=front_end_", "jti=-", "service=-");
    }
}
