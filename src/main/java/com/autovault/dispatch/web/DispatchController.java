package com.autovault.dispatch.web;

import com.autovault.dispatch.api.dto.DispatchDtos.CompleteTripRequest;
import com.autovault.dispatch.api.dto.DispatchDtos.CreateReservationRequest;
import com.autovault.dispatch.api.dto.DispatchDtos.DispatchTripRequest;
import com.autovault.dispatch.api.dto.DispatchDtos.TripReservationResponse;
import com.autovault.dispatch.service.DispatchService;
import jakarta.validation.Valid;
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

    public DispatchController(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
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
}
