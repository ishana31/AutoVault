package com.autovault.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autovault.contracts.api.dto.ContractDtos.CreateContractRequest;
import com.autovault.contracts.domain.FleetContract;
import com.autovault.contracts.domain.SlaTier;
import com.autovault.contracts.service.ContractService;
import com.autovault.dispatch.api.dto.DispatchDtos.CreateReservationRequest;
import com.autovault.dispatch.domain.SwapIncidentReason;
import com.autovault.dispatch.domain.TripReservation;
import com.autovault.dispatch.service.DispatchService;
import com.autovault.dispatch.service.EmergencySwapService;
import com.autovault.dispatch.service.EmergencySwapService.SwapCandidate;
import com.autovault.dispatch.service.EmergencySwapService.SwapVehicleRequest;
import com.autovault.inventory.api.dto.RegisterVehicleRequest;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.inventory.domain.VehicleLifecycleState;
import com.autovault.inventory.service.VehicleInventoryService;
import com.autovault.shared.domain.Money;
import com.autovault.shared.domain.TimeWindow;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import com.autovault.telemetry.api.dto.IngestTelemetryRequest;
import com.autovault.telemetry.service.TelemetryIngestionService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class EmergencySwapServiceTest {

    private static final String VIN_OUTGOING = "5YJ3E1EA4KF317001";
    private static final String VIN_CAND_A = "5YJ3E1EA6KF317002";
    private static final String VIN_CAND_B = "5YJ3E1EA8KF317003";
    private static final String VIN_CAND_C = "5YJ3E1EAXKF317004";
    private static final String VIN_CAND_D = "5YJ3E1EA1KF317005";
    private static final String VIN_CAND_E = "5YJ3E1EA3KF317006";

    @Autowired
    private DispatchService dispatchService;

    @Autowired
    private EmergencySwapService emergencySwapService;

    @Autowired
    private VehicleInventoryService inventoryService;

    @Autowired
    private ContractService contractService;

    @Autowired
    private TelemetryIngestionService telemetryService;

    @Test
    void candidateComparatorOrdersByClassDeltaAscSocDescOdometerAscVinAsc() {
        SwapCandidate upgradeHighSoc = new SwapCandidate(
            VIN_CAND_A, "Model X", VehicleClass.SUV, 2, true,
            new BigDecimal("98.00"), new BigDecimal("360.00"), new BigDecimal("500.00"));
        SwapCandidate exactLowSoc = new SwapCandidate(
            VIN_CAND_B, "Model 3", VehicleClass.COMPACT, 0, false,
            new BigDecimal("70.00"), new BigDecimal("240.00"), new BigDecimal("800.00"));
        SwapCandidate exactHighSocHighOdo = new SwapCandidate(
            VIN_CAND_C, "Model 3", VehicleClass.COMPACT, 0, false,
            new BigDecimal("90.00"), new BigDecimal("310.00"), new BigDecimal("2500.00"));
        SwapCandidate exactHighSocLowOdoVinHigher = new SwapCandidate(
            VIN_CAND_E, "Model 3", VehicleClass.COMPACT, 0, false,
            new BigDecimal("90.00"), new BigDecimal("310.00"), new BigDecimal("1200.00"));
        SwapCandidate exactHighSocLowOdoVinLower = new SwapCandidate(
            VIN_CAND_D, "Model 3", VehicleClass.COMPACT, 0, false,
            new BigDecimal("90.00"), new BigDecimal("310.00"), new BigDecimal("1200.00"));

        List<SwapCandidate> sorted = List.of(
                upgradeHighSoc,
                exactLowSoc,
                exactHighSocHighOdo,
                exactHighSocLowOdoVinHigher,
                exactHighSocLowOdoVinLower)
            .stream()
            .sorted(EmergencySwapService.CANDIDATE_COMPARATOR)
            .toList();

        assertThat(sorted).extracting(SwapCandidate::vin).containsExactly(
            VIN_CAND_D,
            VIN_CAND_E,
            VIN_CAND_C,
            VIN_CAND_B,
            VIN_CAND_A);
    }

    @Test
    void enforcesSlaClassEligibilityForStandardPriorityAndDedicatedTiers() {
        FleetContract standardCompactOnly = buildContract(SlaTier.STANDARD, Set.of(VehicleClass.COMPACT));
        FleetContract standardCompactAndSuv = buildContract(SlaTier.STANDARD, Set.of(VehicleClass.COMPACT, VehicleClass.SUV));
        FleetContract priorityCompactOnly = buildContract(SlaTier.PRIORITY, Set.of(VehicleClass.COMPACT));
        FleetContract dedicatedSuvOnly = buildContract(SlaTier.DEDICATED, Set.of(VehicleClass.SUV));

        // STANDARD strictly restricted to contract-permitted classes and never downgrades
        assertThat(EmergencySwapService.isClassEligibleForSwap(
            standardCompactOnly, VehicleClass.COMPACT, VehicleClass.COMPACT)).isTrue();
        assertThat(EmergencySwapService.isClassEligibleForSwap(
            standardCompactOnly, VehicleClass.COMPACT, VehicleClass.SUV)).isFalse();
        assertThat(EmergencySwapService.isClassEligibleForSwap(
            standardCompactAndSuv, VehicleClass.COMPACT, VehicleClass.SUV)).isTrue();
        assertThat(EmergencySwapService.isClassEligibleForSwap(
            standardCompactAndSuv, VehicleClass.SUV, VehicleClass.COMPACT)).isFalse();

        // PRIORITY allows exact class and upward auto-upgrade even outside contract allowlist, never downgrade
        assertThat(EmergencySwapService.isClassEligibleForSwap(
            priorityCompactOnly, VehicleClass.COMPACT, VehicleClass.COMPACT)).isTrue();
        assertThat(EmergencySwapService.isClassEligibleForSwap(
            priorityCompactOnly, VehicleClass.COMPACT, VehicleClass.SUV)).isTrue();
        assertThat(EmergencySwapService.isClassEligibleForSwap(
            priorityCompactOnly, VehicleClass.COMPACT, VehicleClass.CARGO_VAN)).isTrue();
        assertThat(EmergencySwapService.isClassEligibleForSwap(
            priorityCompactOnly, VehicleClass.CARGO_VAN, VehicleClass.SUV)).isFalse();

        // DEDICATED allows upward auto-upgrade, never downgrade
        assertThat(EmergencySwapService.isClassEligibleForSwap(
            dedicatedSuvOnly, VehicleClass.SUV, VehicleClass.CARGO_VAN)).isTrue();
        assertThat(EmergencySwapService.isClassEligibleForSwap(
            dedicatedSuvOnly, VehicleClass.SUV, VehicleClass.COMPACT)).isFalse();
    }

    @Test
    void findSwapCandidatesFiltersByAvailabilityRangeMaintenanceAndRanksDeterministically() {
        registerContract("CTR-PRI-01", SlaTier.PRIORITY, Set.of(VehicleClass.COMPACT));

        // Outgoing active trip vehicle
        registerVehicle(VIN_OUTGOING, VehicleClass.COMPACT, "1000.00", "90.0", true);
        // Non-available vehicle left in ONBOARDING
        registerVehicle(VIN_CAND_A, VehicleClass.COMPACT, "500.00", "90.0", false);
        // Low battery SoC vehicle (insufficient range for remaining 150 km + 20% buffer)
        registerVehicle(VIN_CAND_B, VehicleClass.COMPACT, "500.00", "18.0", true);
        // Preventive maintenance threshold failure (14900 + 150 >= 15000 km)
        registerVehicle(VIN_CAND_C, VehicleClass.COMPACT, "14900.00", "92.0", true);
        // Eligible SLA auto-upgrade (higher SoC and lower odometer, classTierDelta = 2)
        registerVehicle(VIN_CAND_D, VehicleClass.SUV, "400.00", "95.0", true);
        // Eligible exact booked class match (classTierDelta = 0)
        registerVehicle(VIN_CAND_E, VehicleClass.COMPACT, "1500.00", "82.0", true);

        TripReservation reservation = dispatchService.reserveTrip(new CreateReservationRequest(
            "CTR-PRI-01",
            VIN_OUTGOING,
            "DRV-UNIT-1",
            Instant.parse("2026-07-10T08:00:00Z"),
            Instant.parse("2026-07-10T16:00:00Z"),
            new BigDecimal("200.00")));
        dispatchService.dispatchTrip(reservation.getId(), Instant.parse("2026-07-10T08:00:00Z"));

        List<SwapCandidate> candidates = emergencySwapService.findSwapCandidates(
            reservation.getId(), new BigDecimal("1050.00"));

        assertThat(candidates).hasSize(2);
        // Exact booked class ranks ahead of SLA auto-upgrade despite lower SoC and higher odometer
        assertThat(candidates.get(0).vin()).isEqualTo(VIN_CAND_E);
        assertThat(candidates.get(0).classTierDelta()).isEqualTo(0);
        assertThat(candidates.get(0).slaUpgradeRequired()).isFalse();

        assertThat(candidates.get(1).vin()).isEqualTo(VIN_CAND_D);
        assertThat(candidates.get(1).classTierDelta()).isEqualTo(2);
        assertThat(candidates.get(1).slaUpgradeRequired()).isTrue();
    }

    @Test
    void swapActiveVehicleThrowsDomainRuleViolationOnThirdSwapAttempt() {
        registerContract("CTR-PRI-MAX", SlaTier.PRIORITY, Set.of(VehicleClass.COMPACT));
        registerVehicle(VIN_OUTGOING, VehicleClass.COMPACT, "1000.00", "90.0", true);
        registerVehicle(VIN_CAND_A, VehicleClass.COMPACT, "2000.00", "92.0", true);
        registerVehicle(VIN_CAND_B, VehicleClass.COMPACT, "3000.00", "91.0", true);
        registerVehicle(VIN_CAND_C, VehicleClass.COMPACT, "4000.00", "90.0", true);

        TripReservation reservation = dispatchService.reserveTrip(new CreateReservationRequest(
            "CTR-PRI-MAX",
            VIN_OUTGOING,
            "DRV-MAX",
            Instant.parse("2026-07-10T08:00:00Z"),
            Instant.parse("2026-07-10T16:00:00Z"),
            new BigDecimal("180.00")));
        dispatchService.dispatchTrip(reservation.getId(), Instant.parse("2026-07-10T08:00:00Z"));

        emergencySwapService.swapActiveVehicle(
            reservation.getId(),
            new SwapVehicleRequest(
                SwapIncidentReason.MECHANICAL_FAULT,
                new BigDecimal("1030.00"),
                VIN_CAND_A,
                null,
                "First breakdown",
                Instant.parse("2026-07-10T09:00:00Z")));

        emergencySwapService.swapActiveVehicle(
            reservation.getId(),
            new SwapVehicleRequest(
                SwapIncidentReason.BATTERY_DEPLETION,
                new BigDecimal("2040.00"),
                VIN_CAND_B,
                null,
                "Second breakdown",
                Instant.parse("2026-07-10T10:00:00Z")));

        SwapVehicleRequest thirdRequest = new SwapVehicleRequest(
            SwapIncidentReason.MECHANICAL_FAULT,
            new BigDecimal("3050.00"),
            VIN_CAND_C,
            null,
            "Third breakdown",
            Instant.parse("2026-07-10T11:00:00Z"));

        assertThatThrownBy(() -> emergencySwapService.swapActiveVehicle(reservation.getId(), thirdRequest))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("Maximum of 2 emergency vehicle swaps per reservation");

        assertThat(inventoryService.getByVin(Vin.of(VIN_CAND_C)).getStatus())
            .isEqualTo(VehicleLifecycleState.AVAILABLE);
        assertThat(emergencySwapService.listSwapHistory(reservation.getId())).hasSize(2);
    }

    @Test
    void swapActiveVehicleRejectsNonDispatchedReservationAndNonDriverDamageCharge() {
        registerContract("CTR-PRI-VAL", SlaTier.PRIORITY, Set.of(VehicleClass.COMPACT));
        registerVehicle(VIN_OUTGOING, VehicleClass.COMPACT, "1000.00", "90.0", true);
        registerVehicle(VIN_CAND_A, VehicleClass.COMPACT, "2000.00", "92.0", true);

        TripReservation reservation = dispatchService.reserveTrip(new CreateReservationRequest(
            "CTR-PRI-VAL",
            VIN_OUTGOING,
            "DRV-VAL",
            Instant.parse("2026-07-10T08:00:00Z"),
            Instant.parse("2026-07-10T16:00:00Z"),
            new BigDecimal("120.00")));

        assertThatThrownBy(() -> emergencySwapService.swapActiveVehicle(
            reservation.getId(),
            new SwapVehicleRequest(
                SwapIncidentReason.BATTERY_DEPLETION,
                new BigDecimal("1050.00"),
                null,
                null,
                null,
                null)))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("only allowed for DISPATCHED");

        dispatchService.dispatchTrip(reservation.getId(), Instant.parse("2026-07-10T08:00:00Z"));

        assertThatThrownBy(() -> emergencySwapService.swapActiveVehicle(
            reservation.getId(),
            new SwapVehicleRequest(
                SwapIncidentReason.THERMAL_ALERT,
                new BigDecimal("1050.00"),
                null,
                new BigDecimal("75.00"),
                null,
                null)))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("only be assessed when swap incident reason is DRIVER_DAMAGE");
    }

    private void registerContract(String contractNumber, SlaTier tier, Set<VehicleClass> allowedClasses) {
        contractService.createContract(new CreateContractRequest(
            contractNumber,
            "CUST-" + contractNumber,
            "Test Fleet Corp",
            tier,
            allowedClasses,
            Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-12-31T23:59:59Z"),
            new BigDecimal("200.00"),
            new BigDecimal("30.00"),
            new BigDecimal("200.00"),
            new BigDecimal("0.50"),
            new BigDecimal("0.35")));
    }

    private void registerVehicle(
            String vin, VehicleClass vehicleClass, String odometerKm, String socPercent, boolean activate) {
        inventoryService.registerVehicle(new RegisterVehicleRequest(
            vin,
            "EV-" + vehicleClass.name(),
            vehicleClass,
            new BigDecimal("80.00"),
            new BigDecimal("4.50"),
            new BigDecimal(odometerKm)));
        if (activate) {
            inventoryService.activateVehicle(Vin.of(vin));
        }
        telemetryService.ingestHeartbeat(new IngestTelemetryRequest(
            vin,
            new BigDecimal(odometerKm),
            new BigDecimal(socPercent),
            new BigDecimal("25.0"),
            Set.of(),
            Instant.parse("2026-07-10T07:00:00Z")));
    }

    private static FleetContract buildContract(SlaTier tier, Set<VehicleClass> allowedClasses) {
        return new FleetContract(
            "CTR-TEST-" + tier.name(),
            "CUST-01",
            "Test Fleet Corp",
            tier,
            allowedClasses,
            TimeWindow.between(
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-12-31T23:59:59Z")),
            Money.usd("200.00"),
            Money.usd("30.00"),
            new BigDecimal("200.00"),
            Money.usd("0.50"),
            Money.usd("0.35"));
    }
}
