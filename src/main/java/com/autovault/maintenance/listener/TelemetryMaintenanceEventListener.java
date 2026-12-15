package com.autovault.maintenance.listener;

import com.autovault.maintenance.domain.WorkOrderType;
import com.autovault.maintenance.service.MaintenanceService;
import com.autovault.telemetry.event.BatteryThermalAlertEvent;
import com.autovault.telemetry.event.CriticalDiagnosticFaultEvent;
import com.autovault.telemetry.event.TelemetryHeartbeatIngestedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
public class TelemetryMaintenanceEventListener {

    private final MaintenanceService maintenanceService;

    public TelemetryMaintenanceEventListener(MaintenanceService maintenanceService) {
        this.maintenanceService = maintenanceService;
    }

    @EventListener
    public void onCriticalDiagnosticFault(CriticalDiagnosticFaultEvent event) {
        String reason = "Critical telemetry fault codes detected: "
            + String.join(", ", event.criticalFaultCodes());
        maintenanceService.openAutomatedHoldWorkOrder(
            event.vin(),
            WorkOrderType.DIAGNOSTIC_FAULT,
            event.odometerKm(),
            reason);
    }

    @EventListener
    public void onBatteryThermalAlert(BatteryThermalAlertEvent event) {
        String reason = "Battery thermal alert: %s C exceeded threshold %s C"
            .formatted(event.batteryTempCelsius(), event.thresholdCelsius());
        maintenanceService.openAutomatedHoldWorkOrder(
            event.vin(),
            WorkOrderType.THERMAL_INSPECTION,
            java.math.BigDecimal.ZERO,
            reason);
    }

    @EventListener
    public void onTelemetryHeartbeatIngested(TelemetryHeartbeatIngestedEvent event) {
        maintenanceService.evaluatePreventiveMileageThreshold(event.vin(), event.odometerKm());
    }
}
