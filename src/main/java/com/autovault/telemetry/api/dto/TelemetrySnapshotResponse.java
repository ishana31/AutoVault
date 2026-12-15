package com.autovault.telemetry.api.dto;

import com.autovault.telemetry.domain.VehicleTelemetrySnapshot;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;

public record TelemetrySnapshotResponse(
    String vin,
    BigDecimal odometerKm,
    BigDecimal stateOfChargePercent,
    BigDecimal batteryTempCelsius,
    Set<String> diagnosticFaultCodes,
    Instant recordedAt
) {

    public static TelemetrySnapshotResponse from(VehicleTelemetrySnapshot snapshot) {
        return new TelemetrySnapshotResponse(
            snapshot.getVin().value(),
            snapshot.getOdometerKm(),
            snapshot.getStateOfChargePercent(),
            snapshot.getBatteryTempCelsius(),
            snapshot.getDiagnosticFaultCodes(),
            snapshot.getRecordedAt()
        );
    }
}
