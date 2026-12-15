package com.autovault.inventory.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import com.autovault.shared.exception.InvalidStateTransitionException;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class VehicleLifecycleTest {

    private static final Vin VALID_VIN = Vin.of("5YJ3E1EA2KF317000");

    @Test
    void enforcesCanonicalLifecycleFlowFromOnboardingThroughDispatchAndCharging() {
        Vehicle vehicle = new Vehicle(
            VALID_VIN,
            "Tesla Model 3 Long Range",
            VehicleClass.COMPACT,
            new BigDecimal("75.00"),
            new BigDecimal("6.20"),
            new BigDecimal("120.00"),
            Instant.parse("2026-06-01T00:00:00Z"));

        assertThat(vehicle.getStatus()).isEqualTo(VehicleLifecycleState.ONBOARDING);
        assertThat(vehicle.fullChargeRangeKm()).isEqualByComparingTo("465.00");
        assertThat(vehicle.estimateRangeKm(new BigDecimal("80.0"))).isEqualByComparingTo("372.00");

        vehicle.transitionTo(VehicleLifecycleState.AVAILABLE);
        vehicle.transitionTo(VehicleLifecycleState.RESERVED);
        vehicle.transitionTo(VehicleLifecycleState.IN_TRANSIT);
        vehicle.transitionTo(VehicleLifecycleState.CHARGING);
        vehicle.transitionTo(VehicleLifecycleState.AVAILABLE);

        assertThat(vehicle.getStatus()).isEqualTo(VehicleLifecycleState.AVAILABLE);
    }

    @Test
    void blocksIllegalStateTransitionsAndProtectsDecommissionedTerminalState() {
        Vehicle vehicle = new Vehicle(
            VALID_VIN,
            "Rivian EDV 700",
            VehicleClass.CARGO_VAN,
            new BigDecimal("100.00"),
            new BigDecimal("3.40"),
            BigDecimal.ZERO,
            Instant.now());

        assertThatThrownBy(() -> vehicle.transitionTo(VehicleLifecycleState.IN_TRANSIT))
            .isInstanceOf(InvalidStateTransitionException.class)
            .hasMessageContaining("from ONBOARDING to IN_TRANSIT");

        vehicle.transitionTo(VehicleLifecycleState.AVAILABLE);
        vehicle.transitionTo(VehicleLifecycleState.DECOMMISSIONED);

        assertThatThrownBy(() -> vehicle.transitionTo(VehicleLifecycleState.AVAILABLE))
            .isInstanceOf(InvalidStateTransitionException.class);
        assertThatThrownBy(() -> vehicle.placeOnMaintenanceHold("Post-decommission check"))
            .isInstanceOf(InvalidStateTransitionException.class);
    }

    @Test
    void enforcesMonotonicOdometerUpdates() {
        Vehicle vehicle = new Vehicle(
            VALID_VIN,
            "Hyundai Ioniq 5",
            VehicleClass.SUV,
            new BigDecimal("77.40"),
            new BigDecimal("5.50"),
            new BigDecimal("1500.00"),
            Instant.now());

        vehicle.recordOdometerReading(new BigDecimal("1542.80"));
        assertThat(vehicle.getCurrentOdometerKm()).isEqualByComparingTo("1542.80");

        assertThatThrownBy(() -> vehicle.recordOdometerReading(new BigDecimal("1540.00")))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("Non-monotonic odometer reading");
    }
}
