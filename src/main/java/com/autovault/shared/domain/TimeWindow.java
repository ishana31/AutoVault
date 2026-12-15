package com.autovault.shared.domain;

import com.autovault.shared.exception.DomainRuleViolationException;
import java.time.Duration;
import java.time.Instant;

/**
 * Half-open temporal interval [start, end) supporting reservation overlap and duration math.
 */
public record TimeWindow(Instant start, Instant end) {

    public TimeWindow {
        if (start == null || end == null) {
            throw new DomainRuleViolationException("TimeWindow start and end timestamps must not be null");
        }
        if (!end.isAfter(start)) {
            throw new DomainRuleViolationException(
                "TimeWindow end (%s) must be strictly after start (%s)".formatted(end, start));
        }
    }

    public static TimeWindow between(Instant start, Instant end) {
        return new TimeWindow(start, end);
    }

    /**
     * Two half-open intervals [startA, endA) and [startB, endB) overlap iff startA < endB and startB < endA.
     * Adjacent windows where endA == startB do not overlap.
     */
    public boolean overlaps(TimeWindow other) {
        if (other == null) {
            throw new DomainRuleViolationException("Other TimeWindow must not be null");
        }
        return this.start.isBefore(other.end) && other.start.isBefore(this.end);
    }

    public boolean contains(Instant instant) {
        if (instant == null) {
            return false;
        }
        return !instant.isBefore(start) && instant.isBefore(end);
    }

    public Duration duration() {
        return Duration.between(start, end);
    }

    public long durationMinutes() {
        return duration().toMinutes();
    }

    public long durationHoursCeiling() {
        long minutes = durationMinutes();
        return Math.max(1L, (minutes + 59L) / 60L);
    }

    public long lateReturnMinutes(Instant actualReturnAt) {
        if (actualReturnAt == null || !actualReturnAt.isAfter(end)) {
            return 0L;
        }
        return Duration.between(end, actualReturnAt).toMinutes();
    }
}
