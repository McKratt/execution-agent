package ch.poc.remediation.application.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Sliding-window limit of the calls of each subject. Refused calls are recorded too, so hammering extends the
 * refusal. The memory is bounded twice: at most {@code maxCalls} timestamps per subject and at most
 * {@code maxTrackedSubjects} subjects (least recently used evicted first).
 */
public class SlidingWindowRateLimiter {

    private final int maxCalls;
    private final Duration window;
    private final Clock clock;
    private final Map<String, Deque<Instant>> callsBySubject;

    public SlidingWindowRateLimiter(int maxCalls, Duration window, int maxTrackedSubjects, Clock clock) {
        if (maxCalls < 1 || maxTrackedSubjects < 1 || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("rate limit settings must be positive");
        }
        this.maxCalls = maxCalls;
        this.window = window;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.callsBySubject = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Deque<Instant>> eldest) {
                return size() > maxTrackedSubjects;
            }
        };
    }

    /** Registers a call of {@code subject} and tells whether it is within the limit. */
    public synchronized boolean tryAcquire(String subject) {
        var now = clock.instant();
        var calls = callsBySubject.computeIfAbsent(subject, key -> new ArrayDeque<>());
        // The deque holds the most recent calls (at most maxCalls). The call is refused when the oldest of them
        // is still in the window, that is, when maxCalls calls happened within the window.
        boolean allowed = calls.size() < maxCalls || calls.peekFirst().isBefore(now.minus(window));
        calls.addLast(now);
        while (calls.size() > maxCalls) {
            calls.removeFirst();
        }
        return allowed;
    }

    synchronized int trackedSubjects() {
        return callsBySubject.size();
    }
}
