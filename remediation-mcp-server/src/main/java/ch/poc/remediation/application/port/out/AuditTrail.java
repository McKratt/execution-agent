package ch.poc.remediation.application.port.out;

/** Records who asked what and what was decided. Implementations never throw. */
public interface AuditTrail {

    void record(AuditEvent event);
}
