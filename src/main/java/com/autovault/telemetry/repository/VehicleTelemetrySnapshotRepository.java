package com.autovault.telemetry.repository;

import com.autovault.shared.domain.Vin;
import com.autovault.telemetry.domain.VehicleTelemetrySnapshot;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VehicleTelemetrySnapshotRepository extends JpaRepository<VehicleTelemetrySnapshot, UUID> {

    Optional<VehicleTelemetrySnapshot> findByVin(Vin vin);
}
