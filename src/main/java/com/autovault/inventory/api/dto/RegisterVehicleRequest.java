package com.autovault.inventory.api.dto;

import com.autovault.inventory.domain.VehicleClass;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

public record RegisterVehicleRequest(
    @NotBlank(message = "VIN is required")
    String vin,
    @NotBlank(message = "Model name is required")
    String model,
    @NotNull(message = "Vehicle class is required")
    VehicleClass vehicleClass,
    @NotNull(message = "Battery capacity kWh is required")
    @DecimalMin(value = "1.0", message = "Battery capacity kWh must be at least 1.0")
    BigDecimal batteryCapacityKwh,
    @NotNull(message = "Efficiency km/kWh is required")
    @DecimalMin(value = "0.5", message = "Efficiency km/kWh must be at least 0.5")
    BigDecimal efficiencyKmPerKwh,
    @NotNull(message = "Initial odometer km is required")
    @DecimalMin(value = "0.0", message = "Initial odometer km must not be negative")
    BigDecimal initialOdometerKm
) {
}
