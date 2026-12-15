package com.autovault.contracts.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autovault.inventory.domain.VehicleClass;
import com.autovault.shared.domain.Money;
import com.autovault.shared.domain.TimeWindow;
import com.autovault.shared.exception.DomainRuleViolationException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FleetContractTariffTest {

    @Test
    void computesDailyAndCappedHourlyBaseRatesPlusMileageOverage() {
        FleetContract contract = sampleContract();

        // 4 hours * $25/h = $100 (< $150 daily cap)
        assertThat(contract.calculateDurationBaseCharge(4)).isEqualTo(Money.usd("100.00"));
        // 8 hours * $25/h = $200 -> capped at 1-day rate $150
        assertThat(contract.calculateDurationBaseCharge(8)).isEqualTo(Money.usd("150.00"));
        // 26 hours = 1 full day ($150) + 2 hours ($50) = $200
        assertThat(contract.calculateDurationBaseCharge(26)).isEqualTo(Money.usd("200.00"));

        // Included 200 km; 180 km -> $0 overage; 245.5 km -> 45.5 * $0.40 = $18.20
        assertThat(contract.calculateMileageOverageCharge(new BigDecimal("180.00"))).isEqualTo(Money.zeroUsd());
        assertThat(contract.calculateMileageOverageCharge(new BigDecimal("245.50"))).isEqualTo(Money.usd("18.20"));
    }

    @Test
    void enforcesVehicleClassEligibilityContractWindowAndSuspension() {
        FleetContract contract = sampleContract();
        TimeWindow validTrip = TimeWindow.between(
            Instant.parse("2026-06-10T08:00:00Z"),
            Instant.parse("2026-06-10T18:00:00Z"));

        contract.assertCoversTrip(VehicleClass.CARGO_VAN, validTrip);

        assertThatThrownBy(() -> contract.assertCoversTrip(VehicleClass.SUV, validTrip))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("Vehicle class SUV is not permitted");

        TimeWindow outOfBounds = TimeWindow.between(
            Instant.parse("2027-02-01T08:00:00Z"),
            Instant.parse("2027-02-01T12:00:00Z"));
        assertThatThrownBy(() -> contract.assertCoversTrip(VehicleClass.CARGO_VAN, outOfBounds))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("falls outside contract");

        contract.suspend();
        assertThatThrownBy(() -> contract.assertCoversTrip(VehicleClass.CARGO_VAN, validTrip))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("currently suspended");
    }

    private static FleetContract sampleContract() {
        return new FleetContract(
            "CTR-ACME-2026",
            "ACME-CORP",
            "Acme Last-Mile Logistics",
            SlaTier.PRIORITY,
            Set.of(VehicleClass.COMPACT, VehicleClass.CARGO_VAN),
            TimeWindow.between(
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-12-31T23:59:59Z")),
            Money.usd("150.00"),
            Money.usd("25.00"),
            new BigDecimal("200.00"),
            Money.usd("0.40"),
            Money.usd("0.32"));
    }
}
