package ch.poc.remediation.application.service;

import ch.poc.remediation.domain.ActionKind;
import ch.poc.remediation.domain.ServiceName;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Minimum delay between two identical changes: same subject, same action, same service. A refused call does not
 * restart the delay. The memory is bounded: at most {@code maxTrackedKeys} keys (least recently used evicted first).
 */
public class CooldownGuard {

    private record Key(String subject, ActionKind action, ServiceName service) {
    }

    private final Duration cooldown;
    private final Clock clock;
    private final Map<Key, Instant> lastAcceptedAt;

    public CooldownGuard(Duration cooldown, int maxTrackedKeys, Clock clock) {
        if (cooldown.isNegative() || maxTrackedKeys < 1) {
            throw new IllegalArgumentException("cooldown settings are invalid");
        }
        this.cooldown = cooldown;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.lastAcceptedAt = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Key, Instant> eldest) {
                return size() > maxTrackedKeys;
            }
        };
    }

    /** Registers the call when the delay since the last accepted identical call has elapsed. */
    public synchronized boolean tryAcquire(String subject, ActionKind action, ServiceName service) {
        var now = clock.instant();
        var key = new Key(subject, action, service);
        var last = lastAcceptedAt.get(key);
        if (last != null && now.isBefore(last.plus(cooldown))) {
            return false;
        }
        lastAcceptedAt.put(key, now);
        return true;
    }

    synchronized int trackedKeys() {
        return lastAcceptedAt.size();
    }
}
