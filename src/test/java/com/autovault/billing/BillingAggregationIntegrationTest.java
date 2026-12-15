package com.autovault.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autovault.billing.domain.Invoice;
import com.autovault.billing.domain.LineItemCategory;
import com.autovault.billing.service.InvoiceGenerationService;
import com.autovault.charging.api.dto.ChargingDtos.CompleteChargingSessionRequest;
import com.autovault.charging.api.dto.ChargingDtos.CreateDepotRequest;
import com.autovault.charging.api.dto.ChargingDtos.CreateStallRequest;
import com.autovault.charging.api.dto.ChargingDtos.PlugInSessionRequest;
import com.autovault.charging.domain.ChargingSession;
import com.autovault.charging.service.ChargingSessionService;
import com.autovault.contracts.api.dto.ContractDtos.CreateContractRequest;
import com.autovault.contracts.domain.SlaTier;
import com.autovault.contracts.service.ContractService;
import com.autovault.dispatch.api.dto.DispatchDtos.CompleteTripRequest;
import com.autovault.dispatch.api.dto.DispatchDtos.CreateReservationRequest;
import com.autovault.dispatch.domain.TripReservation;
import com.autovault.dispatch.service.DispatchService;
import com.autovault.inventory.api.dto.RegisterVehicleRequest;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.inventory.service.VehicleInventoryService;
import com.autovault.maintenance.api.dto.CreateWorkOrderRequest;
import com.autovault.maintenance.domain.WorkOrderType;
import com.autovault.maintenance.service.MaintenanceService;
import com.autovault.shared.domain.Money;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import com.autovault.shared.exception.ResourceConflictException;
import com.autovault.telemetry.api.dto.IngestTelemetryRequest;
import com.autovault.telemetry.service.TelemetryIngestionService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class BillingAggregationIntegrationTest {

    private static final String VIN_STR = "5YJ3E1EA2KF317000";

    @Autowired
    private VehicleInventoryService inventoryService;

    @Autowired
    private TelemetryIngestionService telemetryService;

    @Autowired
    private ContractService contractService;

    @Autowired
    private DispatchService dispatchService;

    @Autowired
    private ChargingSessionService chargingService;

    @Autowired
    private MaintenanceService maintenanceService;

    @Autowired
    private InvoiceGenerationService invoiceService;

    @Test
    void aggregatesRentalOverageSlaChargingIdleLatePenaltyDamageAndTierDiscountExactToCent() {
        setupContractVehicleAndDepot();

        TripReservation trip = dispatchService.reserveTrip(new CreateReservationRequest(
            "CTR-DED-2026",
            VIN_STR,
            "DRV-900",
            Instant.parse("2026-07-01T08:00:00Z"),
            Instant.parse("2026-07-01T12:00:00Z"),
            new BigDecimal("120.00")));

        // Cannot bill an incomplete trip
        assertThatThrownBy(() -> invoiceService.generateInvoiceForTrip(trip.getId()))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("non-completed state RESERVED");

        dispatchService.dispatchTrip(trip.getId(), Instant.parse("2026-07-01T08:00:00Z"));

        // Mid-trip fast charge: 40 kWh delivered + 25 min idle (15 min grace -> 10 billable min)
        ChargingSession charge = chargingService.plugInVehicle(new PlugInSessionRequest(
            "LAX-01",
            "DC-01",
            VIN_STR,
            new BigDecimal("150.00"),
            trip.getId(),
            Instant.parse("2026-07-01T10:00:00Z")));
        chargingService.startCharging(charge.getId());
        chargingService.completeSession(
            charge.getId(),
            new CompleteChargingSessionRequest(
                new BigDecimal("40.00"),
                Instant.parse("2026-07-01T10:25:00Z"),
                Instant.parse("2026-07-01T10:50:00Z")));

        // Return 20 min late at 12:20 (plannedStart 08:00 -> 12:20 = 260 min -> 5 ceiling hours)
        // Driven: 1250 - 1000 = 250 km (included 200 km -> 50 km overage)
        dispatchService.completeTrip(
            trip.getId(),
            new CompleteTripRequest(
                new BigDecimal("1250.00"),
                Instant.parse("2026-07-01T12:20:00Z"),
                false));

        // Post-trip rear bumper scuff work order: $85.00 customer charge
        maintenanceService.createWorkOrder(new CreateWorkOrderRequest(
            VIN_STR,
            WorkOrderType.POST_TRIP_DAMAGE,
            new BigDecimal("85.00"),
            trip.getId(),
            "Rear bumper loading dock scuff"));

        Invoice invoice = invoiceService.generateInvoiceForTrip(trip.getId());

        // Expected breakdown:
        // 1. Base rental: 5h * $30.00 = $150.00 (capped against $200 daily -> $150.00)
        // 2. Overage: 50 km * $0.50 = $25.00
        // 3. DEDICATED SLA fee: $35.00
        // 4. Charging energy: 40 kWh * $0.35 = $14.00
        // 5. Charging idle: 10 min * $0.40 = $4.00
        // 6. Late penalty: 20 min * $0.75 = $15.00
        // 7. Damage charge: $85.00
        // Gross subtotal = 150 + 25 + 35 + 14 + 4 + 15 + 85 = $328.00
        // DEDICATED 12% discount on ($150 + $25 = $175) = $21.00
        // Net total = $328.00 - $21.00 = $307.00
        assertThat(invoice.getGrossSubtotal()).isEqualTo(Money.usd("328.00"));
        assertThat(invoice.getDiscountAmount()).isEqualTo(Money.usd("21.00"));
        assertThat(invoice.getTotalAmount()).isEqualTo(Money.usd("307.00"));
        assertThat(invoice.getLineItems()).extracting(item -> item.getCategory())
            .containsExactly(
                LineItemCategory.BASE_DURATION,
                LineItemCategory.MILEAGE_OVERAGE,
                LineItemCategory.SLA_FEE,
                LineItemCategory.CHARGING_ENERGY,
                LineItemCategory.CHARGING_IDLE_FEE,
                LineItemCategory.LATE_RETURN_PENALTY,
                LineItemCategory.MAINTENANCE_DAMAGE,
                LineItemCategory.TIER_DISCOUNT);

        // Duplicate invoice generation for same trip -> 409 Conflict
        assertThatThrownBy(() -> invoiceService.generateInvoiceForTrip(trip.getId()))
            .isInstanceOf(ResourceConflictException.class);
    }

    private void setupContractVehicleAndDepot() {
        contractService.createContract(new CreateContractRequest(
            "CTR-DED-2026",
            "GLOBAL-PARCEL",
            "Global Parcel Express",
            SlaTier.DEDICATED,
            Set.of(VehicleClass.CARGO_VAN),
            Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-12-31T23:59:59Z"),
            new BigDecimal("200.00"),
            new BigDecimal("30.00"),
            new BigDecimal("200.00"),
            new BigDecimal("0.50"),
            new BigDecimal("0.35")));

        inventoryService.registerVehicle(new RegisterVehicleRequest(
            VIN_STR,
            "Rivian EDV 700",
            VehicleClass.CARGO_VAN,
            new BigDecimal("100.00"),
            new BigDecimal("3.80"),
            new BigDecimal("1000.00")));
        inventoryService.activateVehicle(Vin.of(VIN_STR));

        telemetryService.ingestHeartbeat(new IngestTelemetryRequest(
            VIN_STR,
            new BigDecimal("1000.00"),
            new BigDecimal("85.0"),
            new BigDecimal("26.0"),
            Set.of(),
            Instant.parse("2026-07-01T07:00:00Z")));

        chargingService.registerDepot(
            new CreateDepotRequest("LAX-01", "Los Angeles Freight Hub", new BigDecimal("300.00")));
        chargingService.registerStall("LAX-01", new CreateStallRequest("DC-01", new BigDecimal("150.00")));
    }
}
