package com.autovault.dispatch.domain;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autovault.inventory.domain.Vehicle;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class RangeValidationPolicyTest {

    private static final Vehicle COMPACT_EV = new Vehicle(
        Vin.of("5YJ3E1EA2KF317000"),
        "Model 3 Fleet",
        VehicleClass.COMPACT,
        new BigDecimal("75.00"),
        new BigDecimal("6.00"),
        BigDecimal.ZERO,
        Instant.parse("2026-01-01T00:00:00Z"));

    @Test
    void passesWhenEstimatedRangeMeetsExactBufferedDistanceAndReserveFloor() {
        // 80% of 450 km = 360 km; 300 km * (1 + 0.20) = 360 km exact boundary
        assertThatCode(() -> RangeValidationPolicy.assertRangeSufficient(
                COMPACT_EV,
                new BigDecimal("80.00"),
                new BigDecimal("300.00"),
                new BigDecimal("0.20"),
                new BigDecimal("15.00")))
            .doesNotThrowAnyException();
    }

    @Test
    void rejectsWhenSocBelowMinimumReserveFloorEvenForShortRoute() {
        assertThatThrownBy(() -> RangeValidationPolicy.assertRangeSufficient(
                COMPACT_EV,
                new BigDecimal("14.50"),
                new BigDecimal("10.00"),
                new BigDecimal("0.20"),
                new BigDecimal("15.00")))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("below minimum dispatch floor");
    }

    @Test
    void rejectsWhenBufferedRouteExceedsEstimatedRangeByOneKilometer() {
        // 301 km * 1.20 = 361.20 km > 360.00 km
        assertThatThrownBy(() -> RangeValidationPolicy.assertRangeSufficient(
                COMPACT_EV,
                new BigDecimal("80.00"),
                new BigDecimal("301.00"),
                new BigDecimal("0.20"),
                new BigDecimal("15.00")))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("Insufficient battery range");
    }

    @Test
    void doesNotDerateRangeWhenBatteryTempAboveOrEqualToFiveCelsiusOrNull() {
        // 80% of 450 km = 360 km; 300 km * 1.20 = 360 km exact boundary
        assertThatCode(() -> RangeValidationPolicy.assertRangeSufficient(
                COMPACT_EV,
                new BigDecimal("80.00"),
                new BigDecimal("300.00"),
                new BigDecimal("0.20"),
                new BigDecimal("15.00"),
                new BigDecimal("22.0")))
            .doesNotThrowAnyException();

        assertThatCode(() -> RangeValidationPolicy.assertRangeSufficient(
                COMPACT_EV,
                new BigDecimal("80.00"),
                new BigDecimal("300.00"),
                new BigDecimal("0.20"),
                new BigDecimal("15.00"),
                new BigDecimal("5.00")))
            .doesNotThrowAnyException();

        assertThatCode(() -> RangeValidationPolicy.assertRangeSufficient(
                COMPACT_EV,
                new BigDecimal("80.00"),
                new BigDecimal("300.00"),
                new BigDecimal("0.20"),
                new BigDecimal("15.00"),
                null))
            .doesNotThrowAnyException();
    }

    @Test
    void rejectsBorderlineRangeWhenBatteryTempStrictlyBelowFiveCelsius() {
        // 80% of 450 km = 360 km; at 2.0°C derated 20% -> 288.00 km < 360.00 km required
        assertThatThrownBy(() -> RangeValidationPolicy.assertRangeSufficient(
                COMPACT_EV,
                new BigDecimal("80.00"),
                new BigDecimal("300.00"),
                new BigDecimal("0.20"),
                new BigDecimal("15.00"),
                new BigDecimal("2.0")))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("cold-weather derating")
            .hasMessageContaining("288.00 km");

        // Strict < 5.0°C check at 4.99°C
        assertThatThrownBy(() -> RangeValidationPolicy.assertRangeSufficient(
                COMPACT_EV,
                new BigDecimal("80.00"),
                new BigDecimal("300.00"),
                new BigDecimal("0.20"),
                new BigDecimal("15.00"),
                new BigDecimal("4.99")))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("cold-weather derating");
    }

    @Test
    void passesBelowFiveCelsiusWhenDeratedRangeCoversRequiredDistance() {
        // 80% of 450 km = 360 km; derated 20% = 288.00 km; 240 km * 1.20 = 288.00 km exact boundary
        assertThatCode(() -> RangeValidationPolicy.assertRangeSufficient(
                COMPACT_EV,
                new BigDecimal("80.00"),
                new BigDecimal("240.00"),
                new BigDecimal("0.20"),
                new BigDecimal("15.00"),
                new BigDecimal("2.0")))
            .doesNotThrowAnyException();
    }
}
