package com.autovault.charging.service;

import com.autovault.charging.api.dto.ChargingDtos.CompleteChargingSessionRequest;
import com.autovault.charging.api.dto.ChargingDtos.CreateDepotRequest;
import com.autovault.charging.api.dto.ChargingDtos.CreateStallRequest;
import com.autovault.charging.api.dto.ChargingDtos.PlugInSessionRequest;
import com.autovault.charging.domain.ChargerStall;
import com.autovault.charging.domain.ChargingDepot;
import com.autovault.charging.domain.ChargingSession;
import com.autovault.charging.domain.ChargingSessionState;
import com.autovault.charging.domain.DepotLoadBalancer;
import com.autovault.charging.domain.DepotLoadBalancer.SessionDemand;
import com.autovault.charging.repository.ChargerStallRepository;
import com.autovault.charging.repository.ChargingDepotRepository;
import com.autovault.charging.repository.ChargingSessionRepository;
import com.autovault.inventory.domain.Vehicle;
import com.autovault.inventory.domain.VehicleLifecycleState;
import com.autovault.inventory.service.VehicleInventoryService;
import com.autovault.shared.domain.Money;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import com.autovault.shared.exception.ResourceConflictException;
import com.autovault.shared.exception.ResourceNotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChargingSessionService {

    private static final Set<ChargingSessionState> OCCUPIED_STALL_STATES =
        EnumSet.of(ChargingSessionState.PLUGGED_IN, ChargingSessionState.CHARGING);

    private final ChargingDepotRepository depotRepository;
    private final ChargerStallRepository stallRepository;
    private final ChargingSessionRepository sessionRepository;
    private final VehicleInventoryService inventoryService;
    private final long idleGraceMinutes;
    private final Money idleFeePerMinute;

    public ChargingSessionService(
            ChargingDepotRepository depotRepository,
            ChargerStallRepository stallRepository,
            ChargingSessionRepository sessionRepository,
            VehicleInventoryService inventoryService,
            @Value("${autovault.charging.idle-grace-minutes:15}") long idleGraceMinutes,
            @Value("${autovault.charging.idle-fee-per-minute-usd:0.40}") BigDecimal idleFeePerMinuteUsd) {
        this.depotRepository = depotRepository;
        this.stallRepository = stallRepository;
        this.sessionRepository = sessionRepository;
        this.inventoryService = inventoryService;
        this.idleGraceMinutes = idleGraceMinutes;
        this.idleFeePerMinute = Money.usd(idleFeePerMinuteUsd);
    }

    @Transactional
    public ChargingDepot registerDepot(CreateDepotRequest request) {
        if (depotRepository.existsByDepotCodeIgnoreCase(request.depotCode().trim())) {
            throw new ResourceConflictException("Charging depot already exists: " + request.depotCode());
        }
        ChargingDepot depot = new ChargingDepot(
            request.depotCode(), request.name(), request.transformerCapacityKw());
        return depotRepository.save(depot);
    }

    @Transactional
    public ChargerStall registerStall(String depotCode, CreateStallRequest request) {
        ChargingDepot depot = getDepotByCode(depotCode);
        if (stallRepository.existsByDepotIdAndStallNumberIgnoreCase(depot.getId(), request.stallNumber().trim())) {
            throw new ResourceConflictException(
                "Charger stall %s already exists at depot %s".formatted(request.stallNumber(), depot.getDepotCode()));
        }
        ChargerStall stall = new ChargerStall(depot, request.stallNumber(), request.maxKw());
        return stallRepository.save(stall);
    }

    @Transactional
    public ChargingSession plugInVehicle(PlugInSessionRequest request) {
        ChargingDepot depot = getDepotByCode(request.depotCode());
        ChargerStall stall = stallRepository
            .findByDepotIdAndStallNumberIgnoreCase(depot.getId(), request.stallNumber().trim())
            .orElseThrow(() -> new ResourceNotFoundException(
                "ChargerStall", depot.getDepotCode() + "/" + request.stallNumber()));

        if (sessionRepository.existsByStallIdAndStateIn(stall.getId(), OCCUPIED_STALL_STATES)) {
            throw new ResourceConflictException(
                "Charger stall %s at depot %s is currently occupied"
                    .formatted(stall.getStallNumber(), depot.getDepotCode()));
        }

        Vin vin = Vin.of(request.vin());
        Vehicle vehicle = inventoryService.getByVin(vin);
        if (vehicle.getStatus() == VehicleLifecycleState.DECOMMISSIONED) {
            throw new DomainRuleViolationException("Decommissioned vehicle cannot start a charging session");
        }
        if (vehicle.getStatus() == VehicleLifecycleState.AVAILABLE) {
            inventoryService.transitionState(vin, VehicleLifecycleState.CHARGING, null);
        }

        ChargingSession session = new ChargingSession(
            depot,
            stall,
            vin,
            request.requestedMaxKw(),
            request.relatedTripId(),
            request.pluggedInAt());
        return sessionRepository.save(session);
    }

    @Transactional
    public ChargingSession startCharging(UUID sessionId) {
        ChargingSession session = getSession(sessionId);
        session.beginCharging(Instant.now());
        sessionRepository.save(session);
        rebalanceDepotLoad(session.getDepot());
        return getSession(sessionId);
    }

    @Transactional
    public ChargingSession completeSession(UUID sessionId, CompleteChargingSessionRequest request) {
        ChargingSession session = getSession(sessionId);
        session.completeSession(
            request.energyDeliveredKwh(),
            request.chargingFinishedAt(),
            request.unpluggedAt(),
            idleGraceMinutes);
        sessionRepository.save(session);

        Vehicle vehicle = inventoryService.getByVin(session.getVin());
        if (vehicle.getStatus() == VehicleLifecycleState.CHARGING) {
            inventoryService.transitionState(session.getVin(), VehicleLifecycleState.AVAILABLE, null);
        }

        rebalanceDepotLoad(session.getDepot());
        return session;
    }

    @Transactional(readOnly = true)
    public List<ChargingSession> listActiveChargingSessions(String depotCode) {
        ChargingDepot depot = getDepotByCode(depotCode);
        return sessionRepository.findByDepotIdAndState(depot.getId(), ChargingSessionState.CHARGING);
    }

    @Transactional(readOnly = true)
    public List<ChargingSession> findCompletedSessionsForTrip(UUID tripId) {
        return sessionRepository.findByRelatedTripIdAndState(tripId, ChargingSessionState.COMPLETED);
    }

    public Money getIdleFeePerMinute() {
        return idleFeePerMinute;
    }

    public long getIdleGraceMinutes() {
        return idleGraceMinutes;
    }

    @Transactional(readOnly = true)
    public ChargingDepot getDepotByCode(String depotCode) {
        return depotRepository.findByDepotCodeIgnoreCase(depotCode.trim())
            .orElseThrow(() -> new ResourceNotFoundException("ChargingDepot", depotCode));
    }

    @Transactional(readOnly = true)
    public ChargingSession getSession(UUID sessionId) {
        return sessionRepository.findById(sessionId)
            .orElseThrow(() -> new ResourceNotFoundException("ChargingSession", sessionId));
    }

    private void rebalanceDepotLoad(ChargingDepot depot) {
        List<ChargingSession> activeSessions =
            sessionRepository.findByDepotIdAndState(depot.getId(), ChargingSessionState.CHARGING);
        if (activeSessions.isEmpty()) {
            return;
        }
        List<SessionDemand> demands = activeSessions.stream()
            .map(s -> new SessionDemand(s.getId(), s.getRequestedMaxKw()))
            .toList();
        Map<UUID, BigDecimal> allocations =
            DepotLoadBalancer.allocateLoad(depot.getTransformerCapacityKw(), demands);
        for (ChargingSession active : activeSessions) {
            active.updateAllocatedKw(allocations.getOrDefault(active.getId(), BigDecimal.ZERO));
            sessionRepository.save(active);
        }
    }
}
