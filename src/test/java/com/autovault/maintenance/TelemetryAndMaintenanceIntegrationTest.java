package com.autovault.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autovault.inventory.api.dto.RegisterVehicleRequest;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.inventory.domain.VehicleLifecycleState;
import com.autovault.inventory.service.VehicleInventoryService;
import com.autovault.maintenance.api.dto.CompleteWorkOrderRequest;
import com.autovault.maintenance.api.dto.IssueSafetyRecallRequest;
import com.autovault.maintenance.domain.WorkOrder;
import com.autovault.maintenance.domain.WorkOrderStatus;
import com.autovault.maintenance.domain.WorkOrderType;
import com.autovault.maintenance.service.MaintenanceService;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import com.autovault.shared.exception.InvalidStateTransitionException;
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
class TelemetryAndMaintenanceIntegrationTest {

    private static final String VIN_STR = "5YJ3E1EA2KF317000";
    private static final Vin VIN = Vin.of(VIN_STR);

    @Autowired
    private VehicleInventoryService inventoryService;

    @Autowired
    private TelemetryIngestionService telemetryService;

    @Autowired
    private MaintenanceService maintenanceService;

    @Test
    void criticalFaultCodeAndThermalSpikeAutomaticallyPlaceVehicleOnMaintenanceHold() {
        registerAndActivateDefaultVehicle();

        telemetryService.ingestHeartbeat(new IngestTelemetryRequest(
            VIN_STR,
            new BigDecimal("420.50"),
            new BigDecimal("74.0"),
            new BigDecimal("58.5"),
            Set.of("BMS_CELL_IMBALANCE", "TIRE_PRESSURE_LOW"),
            Instant.parse("2026-06-05T10:00:00Z")));

        var vehicle = inventoryService.getByVin(VIN);
        assertThat(vehicle.getStatus()).isEqualTo(VehicleLifecycleState.MAINTENANCE_HOLD);
        assertThat(vehicle.getCurrentOdometerKm()).isEqualByComparingTo("420.50");

        List<WorkOrder> workOrders = maintenanceService.listWorkOrdersForVehicle(VIN);
        assertThat(workOrders).extracting(WorkOrder::getType)
            .containsExactlyInAnyOrder(WorkOrderType.DIAGNOSTIC_FAULT, WorkOrderType.THERMAL_INSPECTION);
    }

    @Test
    void preventiveIntervalTriggersHoldAt15000KmAndCompletingServiceAdvancesNextThreshold() {
        registerAndActivateDefaultVehicle();

        telemetryService.ingestHeartbeat(new IngestTelemetryRequest(
            VIN_STR,
            new BigDecimal("15010.00"),
            new BigDecimal("60.0"),
            new BigDecimal("31.0"),
            Set.of(),
            Instant.parse("2026-06-10T12:00:00Z")));

        assertThat(inventoryService.getByVin(VIN).getStatus())
            .isEqualTo(VehicleLifecycleState.MAINTENANCE_HOLD);

        WorkOrder preventiveOrder = maintenanceService.listWorkOrdersForVehicle(VIN).getFirst();
        assertThat(preventiveOrder.getType()).isEqualTo(WorkOrderType.PREVENTIVE_SERVICE);
        assertThat(preventiveOrder.getStatus()).isEqualTo(WorkOrderStatus.OPEN);

        // Cannot skip IN_PROGRESS directly to COMPLETED
        assertThatThrownBy(() -> maintenanceService.completeWorkOrder(
                preventiveOrder.getId(), new CompleteWorkOrderRequest(new BigDecimal("15012.00"), "Done")))
            .isInstanceOf(InvalidStateTransitionException.class);

        maintenanceService.startWorkOrder(preventiveOrder.getId());
        maintenanceService.completeWorkOrder(
            preventiveOrder.getId(),
            new CompleteWorkOrderRequest(new BigDecimal("15012.00"), "Completed 15k service inspection"));

        assertThat(inventoryService.getByVin(VIN).getStatus()).isEqualTo(VehicleLifecycleState.AVAILABLE);
        assertThat(maintenanceService.nextPreventiveServiceDueKm(VIN)).isEqualByComparingTo("30012.00");
    }

    @Test
    void modelWideSafetyRecallPlacesMatchingVehiclesOnHoldUntilRecallAndWorkOrderClear() {
        registerAndActivateDefaultVehicle();

        maintenanceService.issueSafetyRecall(new IssueSafetyRecallRequest(
            "RCL-2026-HV01",
            "Tesla Model 3 Long Range",
            null,
            "High-voltage contactor firmware update"));

        var heldVehicle = inventoryService.getByVin(VIN);
        assertThat(heldVehicle.getStatus()).isEqualTo(VehicleLifecycleState.MAINTENANCE_HOLD);

        WorkOrder recallOrder = maintenanceService.listWorkOrdersForVehicle(VIN).getFirst();
        maintenanceService.startWorkOrder(recallOrder.getId());
        maintenanceService.completeWorkOrder(
            recallOrder.getId(), new CompleteWorkOrderRequest(null, "Contactor flashed"));

        // Still held while fleet-wide recall remains active
        assertThat(inventoryService.getByVin(VIN).getStatus()).isEqualTo(VehicleLifecycleState.MAINTENANCE_HOLD);

        maintenanceService.resolveSafetyRecall("RCL-2026-HV01");
        inventoryService.releaseMaintenanceHoldIfHeld(VIN);
        assertThat(inventoryService.getByVin(VIN).getStatus()).isEqualTo(VehicleLifecycleState.AVAILABLE);
    }

    @Test
    void rejectsTelemetryWithRegressingOdometer() {
        registerAndActivateDefaultVehicle();
        telemetryService.ingestHeartbeat(new IngestTelemetryRequest(
            VIN_STR,
            new BigDecimal("500.00"),
            new BigDecimal("80.0"),
            new BigDecimal("28.0"),
            Set.of(),
            Instant.now()));

        assertThatThrownBy(() -> telemetryService.ingestHeartbeat(new IngestTelemetryRequest(
                VIN_STR,
                new BigDecimal("495.00"),
                new BigDecimal("79.0"),
                new BigDecimal("28.0"),
                Set.of(),
                Instant.now())))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("Non-monotonic odometer reading");
    }

    private void registerAndActivateDefaultVehicle() {
        inventoryService.registerVehicle(new RegisterVehicleRequest(
            VIN_STR,
            "Tesla Model 3 Long Range",
            VehicleClass.COMPACT,
            new BigDecimal("75.00"),
            new BigDecimal("6.20"),
            new BigDecimal("100.00")));
        inventoryService.activateVehicle(VIN);
    }
}
