package com.autovault.charging.api.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class ChargingDtos {

    private ChargingDtos() {
    }

    public record CreateDepotRequest(
        @NotBlank(message = "Depot code is required")
        String depotCode,
        @NotBlank(message = "Depot name is required")
        String name,
        @NotNull(message = "Transformer capacity kW is required")
        @DecimalMin(value = "10.0", message = "Transformer capacity must be at least 10 kW")
        BigDecimal transformerCapacityKw
    ) {
    }

    public record CreateStallRequest(
        @NotBlank(message = "Stall number is required")
        String stallNumber,
        @NotNull(message = "Max kW is required")
        @DecimalMin(value = "3.0", message = "Stall max kW must be at least 3.0")
        BigDecimal maxKw
    ) {
    }

    public record PlugInSessionRequest(
        @NotBlank(message = "Depot code is required")
        String depotCode,
        @NotBlank(message = "Stall number is required")
        String stallNumber,
        @NotBlank(message = "VIN is required")
        String vin,
        @DecimalMin(value = "1.0", message = "Requested max kW must be positive")
        BigDecimal requestedMaxKw,
        UUID relatedTripId,
        Instant pluggedInAt
    ) {
    }

    public record CompleteChargingSessionRequest(
        @NotNull(message = "Delivered energy kWh is required")
        @DecimalMin(value = "0.0", message = "Delivered energy kWh must not be negative")
        BigDecimal energyDeliveredKwh,
        Instant chargingFinishedAt,
        Instant unpluggedAt
    ) {
    }

    public record DepotResponse(
        UUID id,
        String depotCode,
        String name,
        BigDecimal transformerCapacityKw
    ) {
    }

    public record StallResponse(
        UUID id,
        String depotCode,
        String stallNumber,
        BigDecimal maxKw
    ) {
    }

    public record ChargingSessionResponse(
        UUID id,
        String depotCode,
        String stallNumber,
        String vin,
        UUID relatedTripId,
        String state,
        BigDecimal requestedMaxKw,
        BigDecimal allocatedKw,
        BigDecimal energyDeliveredKwh,
        long totalIdleMinutes,
        long billableIdleMinutes,
        Instant pluggedInAt,
        Instant chargingStartedAt,
        Instant completedAt
    ) {
    }
}
