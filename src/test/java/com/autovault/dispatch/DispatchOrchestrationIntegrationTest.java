package com.autovault.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autovault.contracts.api.dto.ContractDtos.CreateContractRequest;
import com.autovault.contracts.domain.SlaTier;
import com.autovault.contracts.service.ContractService;
import com.autovault.dispatch.api.dto.DispatchDtos.CompleteTripRequest;
import com.autovault.dispatch.api.dto.DispatchDtos.CreateReservationRequest;
import com.autovault.dispatch.domain.TripReservation;
import com.autovault.dispatch.domain.TripStatus;
import com.autovault.dispatch.service.DispatchService;
import com.autovault.inventory.api.dto.RegisterVehicleRequest;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.inventory.domain.VehicleLifecycleState;
import com.autovault.inventory.service.VehicleInventoryService;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import com.autovault.shared.exception.ResourceConflictException;
import com.autovault.telemetry.api.dto.IngestTelemetryRequest;
import com.autovault.telemetry.service.TelemetryIngestionService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class DispatchOrchestrationIntegrationTest {

    private static final String VIN_STR = "5YJ3E1EA2KF317000";
    private static final Vin VIN = Vin.of(VIN_STR);
    private static final String CONTRACT_NO = "CTR-METRO-01";

    @Autowired
    private ContractService contractService;

    @Autowired
    private VehicleInventoryService inventoryService;

    @Autowired
    private TelemetryIngestionService telemetryService;

    @Autowired
    private DispatchService dispatchService;

    @BeforeEach
    void setUp() {
        contractService.createContract(new CreateContractRequest(
            CONTRACT_NO,
            "METRO-FREIGHT",
            "Metro Freight Inc",
            SlaTier.PRIORITY,
            Set.of(VehicleClass.COMPACT, VehicleClass.CARGO_VAN),
            Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-12-31T23:59:59Z"),
            new BigDecimal("140.00"),
            new BigDecimal("22.00"),
            new BigDecimal("150.00"),
            new BigDecimal("0.45"),
            new BigDecimal("0.30")));

        // 75 kWh * 6.00 km/kWh = 450 km full-charge range
        inventoryService.registerVehicle(new RegisterVehicleRequest(
            VIN_STR,
            "Tesla Model 3 Fleet",
            VehicleClass.COMPACT,
            new BigDecimal("75.00"),
            new BigDecimal("6.00"),
            new BigDecimal("1000.00")));
        inventoryService.activateVehicle(VIN);
    }

    @Test
    void blocksReservationWhenBatteryRangeBelowSafetyBufferOrOverlappingTimeWindow() {
        // 60% SoC -> 270 km estimated range; 250 km planned * 1.20 buffer = 300 km required -> REJECTED
        telemetryService.ingestHeartbeat(new IngestTelemetryRequest(
            VIN_STR,
            new BigDecimal("1000.00"),
            new BigDecimal("60.0"),
            new BigDecimal("26.0"),
            Set.of(),
            Instant.parse("2026-06-20T07:00:00Z")));

        assertThatThrownBy(() -> dispatchService.reserveTrip(new CreateReservationRequest(
                CONTRACT_NO,
                VIN_STR,
                "DRV-101",
                Instant.parse("2026-06-20T08:00:00Z"),
                Instant.parse("2026-06-20T14:00:00Z"),
                new BigDecimal("250.00"))))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("Insufficient battery range");

        // Recharge to 80% SoC -> 360 km >= 300 km -> APPROVED
        telemetryService.ingestHeartbeat(new IngestTelemetryRequest(
            VIN_STR,
            new BigDecimal("1000.00"),
            new BigDecimal("80.0"),
            new BigDecimal("27.0"),
            Set.of(),
            Instant.parse("2026-06-20T07:45:00Z")));

        TripReservation first = dispatchService.reserveTrip(new CreateReservationRequest(
            CONTRACT_NO,
            VIN_STR,
            "DRV-101",
            Instant.parse("2026-06-20T08:00:00Z"),
            Instant.parse("2026-06-20T14:00:00Z"),
            new BigDecimal("250.00")));
        assertThat(first.getStatus()).isEqualTo(TripStatus.RESERVED);

        // Overlapping window [12:00, 16:00) -> 409 Conflict
        assertThatThrownBy(() -> dispatchService.reserveTrip(new CreateReservationRequest(
                CONTRACT_NO,
                VIN_STR,
                "DRV-102",
                Instant.parse("2026-06-20T12:00:00Z"),
                Instant.parse("2026-06-20T16:00:00Z"),
                new BigDecimal("80.00"))))
            .isInstanceOf(ResourceConflictException.class)
            .hasMessageContaining("overlapping reservation");
    }

    @Test
    void blocksReservationWhenPreventiveServiceWillBecomeDueDuringPlannedRoute() {
        telemetryService.ingestHeartbeat(new IngestTelemetryRequest(
            VIN_STR,
            new BigDecimal("14880.00"),
            new BigDecimal("90.0"),
            new BigDecimal("25.0"),
            Set.of(),
            Instant.parse("2026-06-21T07:00:00Z")));

        // 14,880 + 180 = 15,060 km >= 15,000 km preventive threshold -> REJECTED
        assertThatThrownBy(() -> dispatchService.reserveTrip(new CreateReservationRequest(
                CONTRACT_NO,
                VIN_STR,
                "DRV-204",
                Instant.parse("2026-06-21T09:00:00Z"),
                Instant.parse("2026-06-21T15:00:00Z"),
                new BigDecimal("180.00"))))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("Preventive maintenance for VIN 5YJ3E1EA2KF317000 is due at 15000");
    }

    @Test
    void executesFullDispatchAndTripCompletionUpdatingDrivenKmAndLateMinutes() {
        telemetryService.ingestHeartbeat(new IngestTelemetryRequest(
            VIN_STR,
            new BigDecimal("1000.00"),
            new BigDecimal("85.0"),
            new BigDecimal("25.0"),
            Set.of(),
            Instant.parse("2026-06-22T07:30:00Z")));

        TripReservation reserved = dispatchService.reserveTrip(new CreateReservationRequest(
            CONTRACT_NO,
            VIN_STR,
            "DRV-300",
            Instant.parse("2026-06-22T08:00:00Z"),
            Instant.parse("2026-06-22T12:00:00Z"),
            new BigDecimal("140.00")));

        TripReservation dispatched = dispatchService.dispatchTrip(
            reserved.getId(), Instant.parse("2026-06-22T08:05:00Z"));
        assertThat(dispatched.getStatus()).isEqualTo(TripStatus.DISPATCHED);
        assertThat(inventoryService.getByVin(VIN).getStatus()).isEqualTo(VehicleLifecycleState.IN_TRANSIT);

        TripReservation completed = dispatchService.completeTrip(
            reserved.getId(),
            new CompleteTripRequest(
                new BigDecimal("1165.40"),
                Instant.parse("2026-06-22T12:30:00Z"),
                false));

        assertThat(completed.getStatus()).isEqualTo(TripStatus.COMPLETED);
        assertThat(completed.getActualDrivenKm()).isEqualByComparingTo("165.40");
        assertThat(completed.getLateReturnMinutes()).isEqualTo(30L);
        assertThat(inventoryService.getByVin(VIN).getStatus()).isEqualTo(VehicleLifecycleState.AVAILABLE);
    }
}
