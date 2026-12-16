package com.autovault.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autovault.billing.domain.Invoice;
import com.autovault.billing.domain.InvoiceLineItem;
import com.autovault.billing.domain.LineItemCategory;
import com.autovault.billing.service.InvoiceGenerationService;
import com.autovault.contracts.api.dto.ContractDtos.CreateContractRequest;
import com.autovault.contracts.domain.SlaTier;
import com.autovault.contracts.service.ContractService;
import com.autovault.dispatch.api.dto.DispatchDtos.CompleteTripRequest;
import com.autovault.dispatch.api.dto.DispatchDtos.CreateReservationRequest;
import com.autovault.dispatch.domain.SwapIncidentReason;
import com.autovault.dispatch.domain.TripReservation;
import com.autovault.dispatch.domain.VehicleSwapRecord;
import com.autovault.dispatch.service.DispatchService;
import com.autovault.dispatch.service.EmergencySwapService;
import com.autovault.dispatch.service.EmergencySwapService.SwapVehicleRequest;
import com.autovault.inventory.api.dto.RegisterVehicleRequest;
import com.autovault.inventory.domain.Vehicle;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.inventory.domain.VehicleLifecycleState;
import com.autovault.inventory.service.VehicleInventoryService;
import com.autovault.maintenance.service.MaintenanceService;
import com.autovault.shared.domain.Money;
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
class MidTripSwapAndBillingIntegrationTest {

    private static final String VIN_COMPACT = "5YJ3E1EA8KF317101";
    private static final String VIN_SUV = "5YJ3E1EAXKF317102";
    private static final String VIN_CARGO = "5YJ3E1EA1KF317103";
    private static final String VIN_EXTRA = "5YJ3E1EA3KF317104";

    @Autowired
    private VehicleInventoryService inventoryService;

    @Autowired
    private TelemetryIngestionService telemetryService;

    @Autowired
    private ContractService contractService;

    @Autowired
    private DispatchService dispatchService;

    @Autowired
    private EmergencySwapService emergencySwapService;

    @Autowired
    private MaintenanceService maintenanceService;

    @Autowired
    private InvoiceGenerationService invoiceService;

    @Test
    void executesTwoMidTripSwapsWithSlaAutoUpgradeMultiLegMileageDamageAndDisruptionCredit() {
        registerContract("CTR-SWAP-DED-01", SlaTier.DEDICATED, Set.of(VehicleClass.COMPACT));
        registerActiveVehicleWithTelemetry(VIN_COMPACT, "Bolt EV", VehicleClass.COMPACT, "65.00", "5.00", "1000.00", "90.0");
        registerActiveVehicleWithTelemetry(VIN_SUV, "Model Y", VehicleClass.SUV, "80.00", "4.50", "2000.00", "88.0");
        registerActiveVehicleWithTelemetry(VIN_CARGO, "Rivian EDV 700", VehicleClass.CARGO_VAN, "100.00", "3.80", "5000.00", "95.0");
        registerActiveVehicleWithTelemetry(VIN_EXTRA, "Rivian EDV 900", VehicleClass.CARGO_VAN, "100.00", "3.80", "6000.00", "92.0");

        TripReservation reservation = dispatchService.reserveTrip(new CreateReservationRequest(
            "CTR-SWAP-DED-01",
            VIN_COMPACT,
            "DRV-SWAP-1",
            Instant.parse("2026-07-15T08:00:00Z"),
            Instant.parse("2026-07-15T12:00:00Z"),
            new BigDecimal("180.00")));
        dispatchService.dispatchTrip(reservation.getId(), Instant.parse("2026-07-15T08:00:00Z"));

        // Swap #1: MECHANICAL_FAULT after 80 km -> DEDICATED auto-upgrades to minimal class delta SUV
        VehicleSwapRecord swap1 = emergencySwapService.swapActiveVehicle(
            reservation.getId(),
            new SwapVehicleRequest(
                SwapIncidentReason.MECHANICAL_FAULT,
                new BigDecimal("1080.00"),
                null,
                null,
                "Inverter coolant pump fault",
                Instant.parse("2026-07-15T09:15:00Z")));

        assertThat(swap1.getSwapSequence()).isEqualTo(1);
        assertThat(swap1.getOutgoingVin()).isEqualTo(Vin.of(VIN_COMPACT));
        assertThat(swap1.getIncomingVin()).isEqualTo(Vin.of(VIN_SUV));
        assertThat(swap1.getLegDrivenKm()).isEqualByComparingTo("80.00");
        assertThat(swap1.isSlaUpgradeApplied()).isTrue();
        assertThat(swap1.getWorkOrderId()).isNotNull();

        Vehicle outgoing1 = inventoryService.getByVin(Vin.of(VIN_COMPACT));
        assertThat(outgoing1.getStatus()).isEqualTo(VehicleLifecycleState.MAINTENANCE_HOLD);
        assertThat(outgoing1.getCurrentOdometerKm()).isEqualByComparingTo("1080.00");
        assertThat(inventoryService.getByVin(Vin.of(VIN_SUV)).getStatus())
            .isEqualTo(VehicleLifecycleState.IN_TRANSIT);

        // Swap #2: DRIVER_DAMAGE after 110 km with $120.00 customer damage fee -> selects VIN_CARGO (higher SoC)
        VehicleSwapRecord swap2 = emergencySwapService.swapActiveVehicle(
            reservation.getId(),
            new SwapVehicleRequest(
                SwapIncidentReason.DRIVER_DAMAGE,
                new BigDecimal("2110.00"),
                null,
                new BigDecimal("120.00"),
                "Curb impact damaged front suspension",
                Instant.parse("2026-07-15T10:45:00Z")));

        assertThat(swap2.getSwapSequence()).isEqualTo(2);
        assertThat(swap2.getOutgoingVin()).isEqualTo(Vin.of(VIN_SUV));
        assertThat(swap2.getIncomingVin()).isEqualTo(Vin.of(VIN_CARGO));
        assertThat(swap2.getLegDrivenKm()).isEqualByComparingTo("110.00");
        assertThat(swap2.isSlaUpgradeApplied()).isTrue();
        assertThat(swap2.getWorkOrderId()).isNotNull();

        assertThat(inventoryService.getByVin(Vin.of(VIN_SUV)).getStatus())
            .isEqualTo(VehicleLifecycleState.MAINTENANCE_HOLD);
        assertThat(inventoryService.getByVin(Vin.of(VIN_CARGO)).getStatus())
            .isEqualTo(VehicleLifecycleState.IN_TRANSIT);

        // Swap #3 must be rejected (max 2 swaps per reservation)
        assertThatThrownBy(() -> emergencySwapService.swapActiveVehicle(
            reservation.getId(),
            new SwapVehicleRequest(
                SwapIncidentReason.BATTERY_DEPLETION,
                new BigDecimal("5020.00"),
                null,
                null,
                "Third swap attempt",
                Instant.parse("2026-07-15T11:15:00Z"))))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("Maximum of 2 emergency vehicle swaps per reservation");

        // Complete final leg (60 km on VIN_CARGO): total distance = 80 + 110 + 60 = 250 km
        TripReservation completed = dispatchService.completeTrip(
            reservation.getId(),
            new CompleteTripRequest(
                new BigDecimal("5060.00"),
                Instant.parse("2026-07-15T12:00:00Z"),
                false));

        assertThat(completed.getActualDrivenKm()).isEqualByComparingTo("250.00");
        assertThat(completed.getOriginalVehicleClass()).isEqualTo(VehicleClass.COMPACT);
        assertThat(completed.getSwapCount()).isEqualTo(2);
        assertThat(inventoryService.getByVin(Vin.of(VIN_CARGO)).getStatus())
            .isEqualTo(VehicleLifecycleState.AVAILABLE);
        assertThat(maintenanceService.calculateTripInspectionAndDamageCharges(reservation.getId()))
            .isEqualTo(Money.usd("120.00"));

        List<VehicleSwapRecord> history = emergencySwapService.listSwapHistory(reservation.getId());
        assertThat(history).hasSize(2);
        assertThat(history).extracting(VehicleSwapRecord::getSwapSequence).containsExactly(1, 2);

        // Generate invoice:
        // 1. Base rental (4h * $30): $120.00 (honored at booked tariff, no upgrade surcharge)
        // 2. Multi-leg mileage overage (250 - 200 = 50 km * $0.50): $25.00
        // 3. DEDICATED SLA fee: $35.00
        // 4. DRIVER_DAMAGE work order charge: $120.00
        // Gross subtotal: $300.00
        // Tier discount (12% on $120 + $25 = $145): -$17.40
        // SLA disruption credit (1 qualifying fleet-fault swap * $75 DEDICATED credit): -$75.00
        // Total discounts & credits: $92.40
        // Net total: $207.60
        Invoice invoice = invoiceService.generateInvoiceForTrip(reservation.getId());
        assertThat(invoice.getGrossSubtotal()).isEqualTo(Money.usd("300.00"));
        assertThat(invoice.getDiscountAmount()).isEqualTo(Money.usd("92.40"));
        assertThat(invoice.getTotalAmount()).isEqualTo(Money.usd("207.60"));
        assertThat(invoice.getLineItems()).extracting(InvoiceLineItem::getCategory).containsExactly(
            LineItemCategory.BASE_DURATION,
            LineItemCategory.MILEAGE_OVERAGE,
            LineItemCategory.SLA_FEE,
            LineItemCategory.MAINTENANCE_DAMAGE,
            LineItemCategory.TIER_DISCOUNT,
            LineItemCategory.SLA_DISRUPTION_CREDIT);

        InvoiceLineItem disruptionCreditItem = invoice.getLineItems().stream()
            .filter(item -> item.getCategory() == LineItemCategory.SLA_DISRUPTION_CREDIT)
            .findFirst()
            .orElseThrow();
        assertThat(disruptionCreditItem.getAmount()).isEqualTo(Money.usd("-75.00"));
    }

    @Test
    void capsSlaDisruptionCreditAtZeroInvoiceFloorWhenCreditsExceedNetBalance() {
        registerContract("CTR-SWAP-FLOOR-01", SlaTier.DEDICATED, Set.of(VehicleClass.COMPACT));
        registerActiveVehicleWithTelemetry(VIN_COMPACT, "Bolt EV", VehicleClass.COMPACT, "65.00", "5.00", "1000.00", "90.0");
        registerActiveVehicleWithTelemetry(VIN_SUV, "Model Y", VehicleClass.SUV, "80.00", "4.50", "2000.00", "92.0");

        TripReservation reservation = dispatchService.reserveTrip(new CreateReservationRequest(
            "CTR-SWAP-FLOOR-01",
            VIN_COMPACT,
            "DRV-FLOOR",
            Instant.parse("2026-07-16T08:00:00Z"),
            Instant.parse("2026-07-16T09:00:00Z"),
            new BigDecimal("40.00")));
        dispatchService.dispatchTrip(reservation.getId(), Instant.parse("2026-07-16T08:00:00Z"));

        emergencySwapService.swapActiveVehicle(
            reservation.getId(),
            new SwapVehicleRequest(
                SwapIncidentReason.THERMAL_ALERT,
                new BigDecimal("1015.00"),
                null,
                null,
                "Battery pack thermal alert",
                Instant.parse("2026-07-16T08:25:00Z")));

        dispatchService.completeTrip(
            reservation.getId(),
            new CompleteTripRequest(
                new BigDecimal("2025.00"),
                Instant.parse("2026-07-16T09:00:00Z"),
                false));

        // 1h * $30 + $35 SLA = $65 gross; 12% of $30 = $3.60 tier discount -> $61.40 remaining
        // DEDICATED credit is $75.00 -> capped at $61.40 so total = $0.00
        Invoice invoice = invoiceService.generateInvoiceForTrip(reservation.getId());
        assertThat(invoice.getGrossSubtotal()).isEqualTo(Money.usd("65.00"));
        assertThat(invoice.getDiscountAmount()).isEqualTo(Money.usd("65.00"));
        assertThat(invoice.getTotalAmount()).isEqualTo(Money.zeroUsd());

        InvoiceLineItem creditItem = invoice.getLineItems().stream()
            .filter(item -> item.getCategory() == LineItemCategory.SLA_DISRUPTION_CREDIT)
            .findFirst()
            .orElseThrow();
        assertThat(creditItem.getAmount()).isEqualTo(Money.usd("-61.40"));
    }

    @Test
    void standardSlaContractBlocksOutOfContractClassUpgradeDuringSwap() {
        registerContract("CTR-SWAP-STD-01", SlaTier.STANDARD, Set.of(VehicleClass.COMPACT));
        registerActiveVehicleWithTelemetry(VIN_COMPACT, "Bolt EV", VehicleClass.COMPACT, "65.00", "5.00", "1000.00", "90.0");
        registerActiveVehicleWithTelemetry(VIN_SUV, "Model Y", VehicleClass.SUV, "80.00", "4.50", "2000.00", "95.0");

        TripReservation reservation = dispatchService.reserveTrip(new CreateReservationRequest(
            "CTR-SWAP-STD-01",
            VIN_COMPACT,
            "DRV-STD",
            Instant.parse("2026-07-17T08:00:00Z"),
            Instant.parse("2026-07-17T12:00:00Z"),
            new BigDecimal("100.00")));
        dispatchService.dispatchTrip(reservation.getId(), Instant.parse("2026-07-17T08:00:00Z"));

        assertThat(emergencySwapService.findSwapCandidates(reservation.getId(), new BigDecimal("1020.00")))
            .isEmpty();

        assertThatThrownBy(() -> emergencySwapService.swapActiveVehicle(
            reservation.getId(),
            new SwapVehicleRequest(
                SwapIncidentReason.MECHANICAL_FAULT,
                new BigDecimal("1020.00"),
                VIN_SUV,
                null,
                null,
                Instant.parse("2026-07-17T09:00:00Z"))))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("not permitted for booked class COMPACT under STANDARD SLA tier");
    }

    private void registerContract(String contractNumber, SlaTier slaTier, Set<VehicleClass> classes) {
        contractService.createContract(new CreateContractRequest(
            contractNumber,
            "CUST-" + contractNumber,
            "Customer " + contractNumber,
            slaTier,
            classes,
            Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-12-31T23:59:59Z"),
            new BigDecimal("200.00"),
            new BigDecimal("30.00"),
            new BigDecimal("200.00"),
            new BigDecimal("0.50"),
            new BigDecimal("0.35")));
    }

    private void registerActiveVehicleWithTelemetry(
            String vin,
            String model,
            VehicleClass vehicleClass,
            String batteryKwh,
            String efficiency,
            String odometerKm,
            String socPercent) {
        inventoryService.registerVehicle(new RegisterVehicleRequest(
            vin,
            model,
            vehicleClass,
            new BigDecimal(batteryKwh),
            new BigDecimal(efficiency),
            new BigDecimal(odometerKm)));
        inventoryService.activateVehicle(Vin.of(vin));
        telemetryService.ingestHeartbeat(new IngestTelemetryRequest(
            vin,
            new BigDecimal(odometerKm),
            new BigDecimal(socPercent),
            new BigDecimal("25.0"),
            Set.of(),
            Instant.parse("2026-07-15T07:00:00Z")));
    }
}
