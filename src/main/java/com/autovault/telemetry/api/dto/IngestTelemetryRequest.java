package com.autovault.telemetry.api.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;

public record IngestTelemetryRequest(
    @NotBlank(message = "VIN is required")
    String vin,
    @NotNull(message = "Odometer reading km is required")
    @DecimalMin(value = "0.0", message = "Odometer reading must not be negative")
    BigDecimal odometerKm,
    @NotNull(message = "State-of-Charge percent is required")
    @DecimalMin(value = "0.0", message = "State-of-Charge must be >= 0")
    @DecimalMax(value = "100.0", message = "State-of-Charge must be <= 100")
    BigDecimal stateOfChargePercent,
    @NotNull(message = "Battery temperature Celsius is required")
    BigDecimal batteryTempCelsius,
    Set<String> diagnosticFaultCodes,
    Instant recordedAt
) {
}
