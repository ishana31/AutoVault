package com.autovault.charging.web;

import com.autovault.charging.api.dto.ChargingDtos.ChargingSessionResponse;
import com.autovault.charging.api.dto.ChargingDtos.CompleteChargingSessionRequest;
import com.autovault.charging.api.dto.ChargingDtos.CreateDepotRequest;
import com.autovault.charging.api.dto.ChargingDtos.CreateStallRequest;
import com.autovault.charging.api.dto.ChargingDtos.DepotResponse;
import com.autovault.charging.api.dto.ChargingDtos.PlugInSessionRequest;
import com.autovault.charging.api.dto.ChargingDtos.StallResponse;
import com.autovault.charging.domain.ChargerStall;
import com.autovault.charging.domain.ChargingDepot;
import com.autovault.charging.domain.ChargingSession;
import com.autovault.charging.service.ChargingSessionService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/charging")
public class ChargingController {

    private final ChargingSessionService chargingService;

    public ChargingController(ChargingSessionService chargingService) {
        this.chargingService = chargingService;
    }

    @PostMapping("/depots")
    @ResponseStatus(HttpStatus.CREATED)
    public DepotResponse registerDepot(@Valid @RequestBody CreateDepotRequest request) {
        ChargingDepot depot = chargingService.registerDepot(request);
        return new DepotResponse(
            depot.getId(), depot.getDepotCode(), depot.getName(), depot.getTransformerCapacityKw());
    }

    @PostMapping("/depots/{depotCode}/stalls")
    @ResponseStatus(HttpStatus.CREATED)
    public StallResponse registerStall(
            @PathVariable String depotCode, @Valid @RequestBody CreateStallRequest request) {
        ChargerStall stall = chargingService.registerStall(depotCode, request);
        return new StallResponse(
            stall.getId(), stall.getDepot().getDepotCode(), stall.getStallNumber(), stall.getMaxKw());
    }

    @PostMapping("/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    public ChargingSessionResponse plugInVehicle(@Valid @RequestBody PlugInSessionRequest request) {
        return toResponse(chargingService.plugInVehicle(request));
    }

    @PostMapping("/sessions/{sessionId}/start")
    public ChargingSessionResponse startCharging(@PathVariable UUID sessionId) {
        return toResponse(chargingService.startCharging(sessionId));
    }

    @PostMapping("/sessions/{sessionId}/complete")
    public ChargingSessionResponse completeSession(
            @PathVariable UUID sessionId,
            @Valid @RequestBody CompleteChargingSessionRequest request) {
        return toResponse(chargingService.completeSession(sessionId, request));
    }

    @GetMapping("/depots/{depotCode}/active-sessions")
    public List<ChargingSessionResponse> listActiveSessions(@PathVariable String depotCode) {
        return chargingService.listActiveChargingSessions(depotCode).stream()
            .map(ChargingController::toResponse)
            .toList();
    }

    private static ChargingSessionResponse toResponse(ChargingSession session) {
        return new ChargingSessionResponse(
            session.getId(),
            session.getDepot().getDepotCode(),
            session.getStall().getStallNumber(),
            session.getVin().value(),
            session.getRelatedTripId(),
            session.getState().name(),
            session.getRequestedMaxKw(),
            session.getAllocatedKw(),
            session.getEnergyDeliveredKwh(),
            session.getTotalIdleMinutes(),
            session.getBillableIdleMinutes(),
            session.getPluggedInAt(),
            session.getChargingStartedAt(),
            session.getCompletedAt());
    }
}
