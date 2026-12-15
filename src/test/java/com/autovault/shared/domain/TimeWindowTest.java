package com.autovault.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autovault.shared.exception.DomainRuleViolationException;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class TimeWindowTest {

    @Test
    void detectsOverlappingHalfOpenWindowsWhileAllowingBackToBackBoundaries() {
        Instant t0 = Instant.parse("2026-06-01T08:00:00Z");
        Instant t1 = Instant.parse("2026-06-01T12:00:00Z");
        Instant t2 = Instant.parse("2026-06-01T16:00:00Z");
        Instant tMid = Instant.parse("2026-06-01T10:30:00Z");

        TimeWindow morning = TimeWindow.between(t0, t1);
        TimeWindow afternoon = TimeWindow.between(t1, t2);
        TimeWindow overlapping = TimeWindow.between(tMid, t2);

        assertThat(morning.overlaps(afternoon)).isFalse();
        assertThat(afternoon.overlaps(morning)).isFalse();
        assertThat(morning.overlaps(overlapping)).isTrue();
        assertThat(morning.contains(t0)).isTrue();
        assertThat(morning.contains(t1)).isFalse();
    }

    @Test
    void calculatesCeilingHoursAndLateReturnMinutes() {
        TimeWindow window = TimeWindow.between(
            Instant.parse("2026-06-01T08:00:00Z"),
            Instant.parse("2026-06-01T10:15:00Z"));

        assertThat(window.durationMinutes()).isEqualTo(135L);
        assertThat(window.durationHoursCeiling()).isEqualTo(3L);
        assertThat(window.lateReturnMinutes(Instant.parse("2026-06-01T10:15:00Z"))).isZero();
        assertThat(window.lateReturnMinutes(Instant.parse("2026-06-01T10:42:00Z"))).isEqualTo(27L);
    }

    @Test
    void rejectsInvertedOrZeroLengthWindows() {
        Instant t = Instant.parse("2026-06-01T08:00:00Z");

        assertThatThrownBy(() -> TimeWindow.between(t, t))
            .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> TimeWindow.between(t.plusSeconds(60), t))
            .isInstanceOf(DomainRuleViolationException.class);
    }
}
