package com.autovault.inventory.api.dto;

import com.autovault.inventory.domain.Vehicle;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.inventory.domain.VehicleLifecycleState;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record VehicleResponse(
    UUID id,
    String vin,
    String model,
    VehicleClass vehicleClass,
    BigDecimal batteryCapacityKwh,
    BigDecimal efficiencyKmPerKwh,
    BigDecimal fullChargeRangeKm,
    BigDecimal currentOdometerKm,
    VehicleLifecycleState status,
    String holdReason,
    Instant registeredAt,
    Instant updatedAt
) {

    public static VehicleResponse from(Vehicle vehicle) {
        return new VehicleResponse(
            vehicle.getId(),
            vehicle.getVin().value(),
            vehicle.getModel(),
            vehicle.getVehicleClass(),
            vehicle.getBatteryCapacityKwh(),
            vehicle.getEfficiencyKmPerKwh(),
            vehicle.fullChargeRangeKm(),
            vehicle.getCurrentOdometerKm(),
            vehicle.getStatus(),
            vehicle.getHoldReason(),
            vehicle.getRegisteredAt(),
            vehicle.getUpdatedAt()
        );
    }
}
