package com.autovault.charging.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import com.autovault.shared.exception.InvalidStateTransitionException;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ChargingSessionDomainTest {

    private static final Vin VIN = Vin.of("5YJ3E1EA2KF317000");

    @Test
    void capsSessionRequestedPowerAtStallHardwareCeiling() {
        ChargingDepot depot = new ChargingDepot("NYC-01", "Queens Depot", new BigDecimal("500.00"));
        ChargerStall stall = new ChargerStall(depot, "DC-01", new BigDecimal("120.00"));

        ChargingSession session = new ChargingSession(
            depot, stall, VIN, new BigDecimal("250.00"), null, Instant.parse("2026-06-01T10:00:00Z"));

        assertThat(session.getRequestedMaxKw()).isEqualByComparingTo("120.00");
        assertThat(session.getState()).isEqualTo(ChargingSessionState.PLUGGED_IN);
    }

    @Test
    void enforcesIdleFeeGraceWindowExactlyAtBoundary() {
        ChargingDepot depot = new ChargingDepot("NYC-01", "Queens Depot", new BigDecimal("500.00"));
        ChargerStall stall = new ChargerStall(depot, "DC-01", new BigDecimal("150.00"));

        ChargingSession withinGrace = new ChargingSession(
            depot, stall, VIN, new BigDecimal("150.00"), null, Instant.parse("2026-06-01T10:00:00Z"));
        withinGrace.beginCharging(Instant.parse("2026-06-01T10:01:00Z"));
        withinGrace.completeSession(
            new BigDecimal("40.00"),
            Instant.parse("2026-06-01T10:30:00Z"),
            Instant.parse("2026-06-01T10:45:00Z"),
            15L);

        assertThat(withinGrace.getTotalIdleMinutes()).isEqualTo(15L);
        assertThat(withinGrace.getBillableIdleMinutes()).isZero();
    }

    @Test
    void rejectsStallRatingExceedingDepotTransformerAndReopeningCompletedSession() {
        ChargingDepot depot = new ChargingDepot("BOS-01", "Boston Harbor", new BigDecimal("100.00"));

        assertThatThrownBy(() -> new ChargerStall(depot, "MEGA-01", new BigDecimal("150.00")))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("cannot exceed depot transformer capacity");

        ChargerStall validStall = new ChargerStall(depot, "AC-01", new BigDecimal("22.00"));
        ChargingSession session = new ChargingSession(
            depot, validStall, VIN, null, null, Instant.parse("2026-06-01T10:00:00Z"));
        session.completeSession(BigDecimal.ZERO, null, Instant.parse("2026-06-01T10:05:00Z"), 15L);

        assertThatThrownBy(() -> session.beginCharging(Instant.parse("2026-06-01T10:06:00Z")))
            .isInstanceOf(InvalidStateTransitionException.class);
    }
}
