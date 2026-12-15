package com.autovault.telemetry.service;

import com.autovault.inventory.service.VehicleInventoryService;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.ResourceNotFoundException;
import com.autovault.telemetry.api.dto.IngestTelemetryRequest;
import com.autovault.telemetry.domain.VehicleTelemetrySnapshot;
import com.autovault.telemetry.event.BatteryThermalAlertEvent;
import com.autovault.telemetry.event.CriticalDiagnosticFaultEvent;
import com.autovault.telemetry.event.TelemetryHeartbeatIngestedEvent;
import com.autovault.telemetry.repository.VehicleTelemetrySnapshotRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TelemetryIngestionService {

    private final VehicleTelemetrySnapshotRepository snapshotRepository;
    private final VehicleInventoryService inventoryService;
    private final ApplicationEventPublisher eventPublisher;
    private final BigDecimal criticalBatteryTempCelsius;

    public TelemetryIngestionService(
            VehicleTelemetrySnapshotRepository snapshotRepository,
            VehicleInventoryService inventoryService,
            ApplicationEventPublisher eventPublisher,
            @Value("${autovault.maintenance.critical-battery-temp-celsius:55.0}")
            BigDecimal criticalBatteryTempCelsius) {
        this.snapshotRepository = snapshotRepository;
        this.inventoryService = inventoryService;
        this.eventPublisher = eventPublisher;
        this.criticalBatteryTempCelsius = criticalBatteryTempCelsius;
    }

    @Transactional
    public VehicleTelemetrySnapshot ingestHeartbeat(IngestTelemetryRequest request) {
        Vin vin = Vin.of(request.vin());
        Instant occurredAt = request.recordedAt() != null ? request.recordedAt() : Instant.now();

        // Synchronizes & enforces monotonic odometer against the authoritative fleet vehicle registry
        inventoryService.synchronizeOdometer(vin, request.odometerKm());

        VehicleTelemetrySnapshot snapshot = snapshotRepository.findByVin(vin)
            .map(existing -> {
                existing.applyReading(
                    request.odometerKm(),
                    request.stateOfChargePercent(),
                    request.batteryTempCelsius(),
                    request.diagnosticFaultCodes(),
                    occurredAt);
                return existing;
            })
            .orElseGet(() -> new VehicleTelemetrySnapshot(
                vin,
                request.odometerKm(),
                request.stateOfChargePercent(),
                request.batteryTempCelsius(),
                request.diagnosticFaultCodes(),
                occurredAt));

        VehicleTelemetrySnapshot saved = snapshotRepository.save(snapshot);

        eventPublisher.publishEvent(new TelemetryHeartbeatIngestedEvent(
            UUID.randomUUID(),
            vin,
            saved.getOdometerKm(),
            saved.getStateOfChargePercent(),
            occurredAt));

        Set<String> criticalFaults =
            VehicleTelemetrySnapshot.extractCriticalFaultCodes(request.diagnosticFaultCodes());
        if (!criticalFaults.isEmpty()) {
            eventPublisher.publishEvent(new CriticalDiagnosticFaultEvent(
                UUID.randomUUID(),
                vin,
                criticalFaults,
                saved.getOdometerKm(),
                occurredAt));
        }

        if (saved.getBatteryTempCelsius().compareTo(criticalBatteryTempCelsius) >= 0) {
            eventPublisher.publishEvent(new BatteryThermalAlertEvent(
                UUID.randomUUID(),
                vin,
                saved.getBatteryTempCelsius(),
                criticalBatteryTempCelsius,
                occurredAt));
        }

        return saved;
    }

    @Transactional(readOnly = true)
    public VehicleTelemetrySnapshot getLatestSnapshot(Vin vin) {
        return snapshotRepository.findByVin(vin)
            .orElseThrow(() -> new ResourceNotFoundException("TelemetrySnapshot", vin.value()));
    }

    @Transactional(readOnly = true)
    public Optional<VehicleTelemetrySnapshot> findLatestSnapshot(Vin vin) {
        return snapshotRepository.findByVin(vin);
    }
}
