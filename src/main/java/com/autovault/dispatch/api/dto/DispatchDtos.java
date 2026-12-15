package com.autovault.dispatch.api.dto;

import com.autovault.dispatch.domain.TripReservation;
import com.autovault.dispatch.domain.TripStatus;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class DispatchDtos {

    private DispatchDtos() {
    }

    public record CreateReservationRequest(
        @NotBlank(message = "Contract number is required")
        String contractNumber,
        @NotBlank(message = "VIN is required")
        String vin,
        @NotBlank(message = "Driver ID is required")
        String driverId,
        @NotNull(message = "Planned start timestamp is required")
        Instant plannedStart,
        @NotNull(message = "Planned end timestamp is required")
        Instant plannedEnd,
        @NotNull(message = "Planned distance km is required")
        @DecimalMin(value = "1.0", message = "Planned distance km must be at least 1.0")
        BigDecimal plannedDistanceKm
    ) {
    }

    public record DispatchTripRequest(
        Instant dispatchedAt
    ) {
    }

    public record CompleteTripRequest(
        @NotNull(message = "Ending odometer km is required")
        @DecimalMin(value = "0.0", message = "Ending odometer km must not be negative")
        BigDecimal endingOdometerKm,
        Instant actualReturnAt,
        boolean returnToCharger
    ) {
    }

    public record TripReservationResponse(
        UUID id,
        String contractNumber,
        String vin,
        String driverId,
        Instant plannedStart,
        Instant plannedEnd,
        BigDecimal plannedDistanceKm,
        TripStatus status,
        Instant dispatchedAt,
        BigDecimal startOdometerKm,
        BigDecimal endOdometerKm,
        BigDecimal actualDrivenKm,
        Instant actualReturnAt,
        long lateReturnMinutes
    ) {
        public static TripReservationResponse from(TripReservation reservation) {
            return new TripReservationResponse(
                reservation.getId(),
                reservation.getContractNumber(),
                reservation.getVin().value(),
                reservation.getDriverId(),
                reservation.getPlannedWindow().start(),
                reservation.getPlannedWindow().end(),
                reservation.getPlannedDistanceKm(),
                reservation.getStatus(),
                reservation.getDispatchedAt(),
                reservation.getStartOdometerKm(),
                reservation.getEndOdometerKm(),
                reservation.getActualDrivenKm(),
                reservation.getActualReturnAt(),
                reservation.getLateReturnMinutes());
        }
    }
}
