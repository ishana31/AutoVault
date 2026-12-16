package com.autovault.dispatch.web;

import com.autovault.dispatch.api.dto.DispatchDtos.CompleteTripRequest;
import com.autovault.dispatch.api.dto.DispatchDtos.CreateReservationRequest;
import com.autovault.dispatch.api.dto.DispatchDtos.DispatchTripRequest;
import com.autovault.dispatch.api.dto.DispatchDtos.TripReservationResponse;
import com.autovault.dispatch.domain.SwapIncidentReason;
import com.autovault.dispatch.domain.VehicleSwapRecord;
import com.autovault.dispatch.service.DispatchService;
import com.autovault.dispatch.service.EmergencySwapService;
import com.autovault.dispatch.service.EmergencySwapService.SwapCandidate;
import com.autovault.dispatch.service.EmergencySwapService.SwapVehicleRequest;
import com.autovault.inventory.domain.VehicleClass;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/dispatch")
public class DispatchController {

    private final DispatchService dispatchService;
    private final EmergencySwapService emergencySwapService;

    public DispatchController(
            DispatchService dispatchService,
            EmergencySwapService emergencySwapService) {
        this.dispatchService = dispatchService;
        this.emergencySwapService = emergencySwapService;
    }

    @PostMapping("/reservations")
    @ResponseStatus(HttpStatus.CREATED)
    public TripReservationResponse createReservation(
            @Valid @RequestBody CreateReservationRequest request) {
        return TripReservationResponse.from(dispatchService.reserveTrip(request));
    }

    @GetMapping("/reservations/{reservationId}")
    public TripReservationResponse getReservation(@PathVariable UUID reservationId) {
        return TripReservationResponse.from(dispatchService.getReservation(reservationId));
    }

    @GetMapping("/reservations")
    public List<TripReservationResponse> listByContract(@RequestParam String contractNumber) {
        return dispatchService.listByContract(contractNumber).stream()
            .map(TripReservationResponse::from)
            .toList();
    }

    @PostMapping("/reservations/{reservationId}/dispatch")
    public TripReservationResponse dispatchTrip(
            @PathVariable UUID reservationId,
            @RequestBody(required = false) DispatchTripRequest request) {
        return TripReservationResponse.from(
            dispatchService.dispatchTrip(reservationId, request != null ? request.dispatchedAt() : null));
    }

    @PostMapping("/reservations/{reservationId}/complete")
    public TripReservationResponse completeTrip(
            @PathVariable UUID reservationId,
            @Valid @RequestBody CompleteTripRequest request) {
        return TripReservationResponse.from(dispatchService.completeTrip(reservationId, request));
    }

    @PostMapping("/reservations/{reservationId}/cancel")
    public TripReservationResponse cancelReservation(@PathVariable UUID reservationId) {
        return TripReservationResponse.from(dispatchService.cancelReservation(reservationId));
    }

    @PostMapping("/reservations/{reservationId}/swap-vehicle")
    @ResponseStatus(HttpStatus.CREATED)
    public VehicleSwapResponse swapVehicle(
            @PathVariable UUID reservationId,
            @Valid @RequestBody SwapVehicleRequest request) {
        return VehicleSwapResponse.from(emergencySwapService.swapActiveVehicle(reservationId, request));
    }

    @GetMapping("/reservations/{reservationId}/swaps")
    public List<VehicleSwapResponse> listSwaps(@PathVariable UUID reservationId) {
        return emergencySwapService.listSwapHistory(reservationId).stream()
            .map(VehicleSwapResponse::from)
            .toList();
    }

    @GetMapping("/reservations/{reservationId}/swap-candidates")
    public List<SwapCandidate> listSwapCandidates(
            @PathVariable UUID reservationId,
            @RequestParam(required = false) BigDecimal currentOdometerKm) {
        return emergencySwapService.findSwapCandidates(reservationId, currentOdometerKm);
    }

    public record VehicleSwapResponse(
        UUID id,
        UUID reservationId,
        int swapSequence,
        String outgoingVin,
        String incomingVin,
        VehicleClass outgoingVehicleClass,
        VehicleClass incomingVehicleClass,
        BigDecimal outgoingStartOdometerKm,
        BigDecimal outgoingIncidentOdometerKm,
        BigDecimal legDrivenKm,
        BigDecimal incomingStartOdometerKm,
        SwapIncidentReason incidentReason,
        boolean slaUpgradeApplied,
        UUID workOrderId,
        String notes,
        Instant swappedAt
    ) {
        public static VehicleSwapResponse from(VehicleSwapRecord record) {
            return new VehicleSwapResponse(
                record.getId(),
                record.getReservationId(),
                record.getSwapSequence(),
                record.getOutgoingVin().value(),
                record.getIncomingVin().value(),
                record.getOutgoingVehicleClass(),
                record.getIncomingVehicleClass(),
                record.getOutgoingStartOdometerKm(),
                record.getOutgoingIncidentOdometerKm(),
                record.getLegDrivenKm(),
                record.getIncomingStartOdometerKm(),
                record.getIncidentReason(),
                record.isSlaUpgradeApplied(),
                record.getWorkOrderId(),
                record.getNotes(),
                record.getSwappedAt());
        }
    }
}
