package com.autovault.dispatch.service;

import com.autovault.contracts.service.ContractService;
import com.autovault.dispatch.api.dto.DispatchDtos.CompleteTripRequest;
import com.autovault.dispatch.api.dto.DispatchDtos.CreateReservationRequest;
import com.autovault.dispatch.domain.RangeValidationPolicy;
import com.autovault.dispatch.domain.TripReservation;
import com.autovault.dispatch.domain.TripStatus;
import com.autovault.dispatch.repository.TripReservationRepository;
import com.autovault.inventory.domain.Vehicle;
import com.autovault.inventory.domain.VehicleLifecycleState;
import com.autovault.inventory.service.VehicleInventoryService;
import com.autovault.maintenance.service.MaintenanceService;
import com.autovault.shared.domain.TimeWindow;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import com.autovault.shared.exception.InvalidStateTransitionException;
import com.autovault.shared.exception.ResourceConflictException;
import com.autovault.shared.exception.ResourceNotFoundException;
import com.autovault.telemetry.domain.VehicleTelemetrySnapshot;
import com.autovault.telemetry.service.TelemetryIngestionService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DispatchService {

    private static final Set<TripStatus> ACTIVE_WINDOW_STATUSES =
        EnumSet.of(TripStatus.RESERVED, TripStatus.DISPATCHED);

    private final TripReservationRepository reservationRepository;
    private final ContractService contractService;
    private final VehicleInventoryService inventoryService;
    private final TelemetryIngestionService telemetryService;
    private final MaintenanceService maintenanceService;
    private final BigDecimal safetyBufferRatio;
    private final BigDecimal minimumReserveSocPercent;

    public DispatchService(
            TripReservationRepository reservationRepository,
            ContractService contractService,
            VehicleInventoryService inventoryService,
            TelemetryIngestionService telemetryService,
            MaintenanceService maintenanceService,
            @Value("${autovault.dispatch.range-safety-buffer-ratio:0.20}") BigDecimal safetyBufferRatio,
            @Value("${autovault.dispatch.minimum-reserve-soc-percent:15.0}") BigDecimal minimumReserveSocPercent) {
        this.reservationRepository = reservationRepository;
        this.contractService = contractService;
        this.inventoryService = inventoryService;
        this.telemetryService = telemetryService;
        this.maintenanceService = maintenanceService;
        this.safetyBufferRatio = safetyBufferRatio;
        this.minimumReserveSocPercent = minimumReserveSocPercent;
    }

    @Transactional
    public TripReservation reserveTrip(CreateReservationRequest request) {
        Vin vin = Vin.of(request.vin());
        TimeWindow requestedWindow = TimeWindow.between(request.plannedStart(), request.plannedEnd());
        Vehicle vehicle = inventoryService.getByVin(vin);

        // 1. Corporate contract & vehicle-class eligibility
        contractService.validateContractEligibility(
            request.contractNumber(), vehicle.getVehicleClass(), requestedWindow);

        // 2. Maintenance hold, recall, open work-orders & upcoming preventive threshold
        maintenanceService.assertDispatchEligible(vehicle, request.plannedDistanceKm());

        // 3. No overlapping reservations in TimeWindow
        assertNoOverlappingReservations(vin, requestedWindow, null);

        // 4. Inventory readiness check
        if (vehicle.getStatus() != VehicleLifecycleState.AVAILABLE
                && vehicle.getStatus() != VehicleLifecycleState.RESERVED) {
            throw new InvalidStateTransitionException(
                "Vehicle %s cannot be reserved while in state %s".formatted(vin, vehicle.getStatus()));
        }

        // 5. Telemetry battery SoC & range safety buffer validation
        assertSufficientBatteryRange(vehicle, request.plannedDistanceKm());

        TripReservation reservation = new TripReservation(
            request.contractNumber(),
            vin,
            vehicle.getVehicleClass(),
            request.driverId(),
            requestedWindow,
            request.plannedDistanceKm(),
            Instant.now());
        reservation.confirmReservation();

        if (vehicle.getStatus() == VehicleLifecycleState.AVAILABLE) {
            inventoryService.transitionState(vin, VehicleLifecycleState.RESERVED, null);
        }

        return reservationRepository.save(reservation);
    }

    @Transactional
    public TripReservation dispatchTrip(UUID reservationId, Instant dispatchedAt) {
        TripReservation reservation = getReservation(reservationId);
        Vehicle vehicle = inventoryService.getByVin(reservation.getVin());

        // Re-validate maintenance & telemetry immediately prior to road release
        maintenanceService.assertDispatchEligible(vehicle, reservation.getPlannedDistanceKm());
        assertSufficientBatteryRange(vehicle, reservation.getPlannedDistanceKm());

        if (vehicle.getStatus() == VehicleLifecycleState.AVAILABLE) {
            inventoryService.transitionState(reservation.getVin(), VehicleLifecycleState.RESERVED, null);
        }
        inventoryService.transitionState(reservation.getVin(), VehicleLifecycleState.IN_TRANSIT, null);

        reservation.markDispatched(vehicle.getCurrentOdometerKm(), dispatchedAt);
        return reservationRepository.save(reservation);
    }

    @Transactional
    public TripReservation completeTrip(UUID reservationId, CompleteTripRequest request) {
        TripReservation reservation = getReservation(reservationId);
        reservation.completeTrip(request.endingOdometerKm(), request.actualReturnAt());
        TripReservation saved = reservationRepository.save(reservation);

        Vin vin = reservation.getVin();
        inventoryService.synchronizeOdometer(vin, request.endingOdometerKm());
        maintenanceService.evaluatePreventiveMileageThreshold(vin, request.endingOdometerKm());

        Vehicle refreshed = inventoryService.getByVin(vin);
        if (refreshed.getStatus() == VehicleLifecycleState.IN_TRANSIT) {
            if (request.returnToCharger()) {
                inventoryService.transitionState(vin, VehicleLifecycleState.CHARGING, null);
            } else {
                inventoryService.transitionState(vin, VehicleLifecycleState.AVAILABLE, null);
                boolean hasRemainingReservations = !reservationRepository
                    .findByVinAndStatusIn(vin, Set.of(TripStatus.RESERVED))
                    .isEmpty();
                if (hasRemainingReservations) {
                    inventoryService.transitionState(vin, VehicleLifecycleState.RESERVED, null);
                }
            }
        }
        return saved;
    }

    @Transactional
    public TripReservation cancelReservation(UUID reservationId) {
        TripReservation reservation = getReservation(reservationId);
        reservation.cancel();
        TripReservation saved = reservationRepository.save(reservation);

        Vin vin = reservation.getVin();
        Vehicle vehicle = inventoryService.getByVin(vin);
        if (vehicle.getStatus() == VehicleLifecycleState.RESERVED) {
            boolean otherReservedRemaining = !reservationRepository
                .findByVinAndStatusIn(vin, Set.of(TripStatus.RESERVED))
                .isEmpty();
            if (!otherReservedRemaining) {
                inventoryService.transitionState(vin, VehicleLifecycleState.AVAILABLE, null);
            }
        }
        return saved;
    }

    @Transactional(readOnly = true)
    public TripReservation getReservation(UUID reservationId) {
        return reservationRepository.findById(reservationId)
            .orElseThrow(() -> new ResourceNotFoundException("TripReservation", reservationId));
    }

    @Transactional(readOnly = true)
    public List<TripReservation> listByContract(String contractNumber) {
        return reservationRepository.findByContractNumberIgnoreCaseOrderByCreatedAtDesc(contractNumber.trim());
    }

    public boolean hasOverlappingReservations(
            Vin vin, TimeWindow candidateWindow, UUID excludeReservationId) {
        List<TripReservation> existing = reservationRepository.findByVinAndStatusIn(vin, ACTIVE_WINDOW_STATUSES);
        for (TripReservation active : existing) {
            if (excludeReservationId != null && excludeReservationId.equals(active.getId())) {
                continue;
            }
            if (active.getPlannedWindow().overlaps(candidateWindow)) {
                return true;
            }
        }
        return false;
    }

    public void assertNoOverlappingReservations(
            Vin vin, TimeWindow candidateWindow, UUID excludeReservationId) {
        List<TripReservation> existing = reservationRepository.findByVinAndStatusIn(vin, ACTIVE_WINDOW_STATUSES);
        for (TripReservation active : existing) {
            if (excludeReservationId != null && excludeReservationId.equals(active.getId())) {
                continue;
            }
            if (active.getPlannedWindow().overlaps(candidateWindow)) {
                throw new ResourceConflictException(
                    "Vehicle %s already has an overlapping reservation (%s) during [%s, %s)"
                        .formatted(
                            vin,
                            active.getId(),
                            active.getPlannedWindow().start(),
                            active.getPlannedWindow().end()));
            }
        }
    }

    public boolean hasSufficientBatteryRange(Vehicle vehicle, BigDecimal requiredDistanceKm) {
        try {
            assertSufficientBatteryRange(vehicle, requiredDistanceKm);
            return true;
        } catch (DomainRuleViolationException ex) {
            return false;
        }
    }

    public void assertSufficientBatteryRange(Vehicle vehicle, BigDecimal plannedDistanceKm) {
        VehicleTelemetrySnapshot snapshot = telemetryService.findLatestSnapshot(vehicle.getVin())
            .orElseThrow(() -> new DomainRuleViolationException(
                "Telemetry State-of-Charge snapshot is required before dispatching VIN " + vehicle.getVin()));

        BigDecimal effectiveDistance = plannedDistanceKm != null ? plannedDistanceKm : BigDecimal.ZERO;
        if (effectiveDistance.compareTo(BigDecimal.ZERO) <= 0) {
            if (snapshot.getStateOfChargePercent().compareTo(minimumReserveSocPercent) < 0) {
                throw new DomainRuleViolationException(
                    "Vehicle %s battery SoC (%s%%) is below minimum reserve (%s%%)"
                        .formatted(vehicle.getVin(), snapshot.getStateOfChargePercent(), minimumReserveSocPercent));
            }
            return;
        }

        RangeValidationPolicy.assertRangeSufficient(
            vehicle,
            snapshot.getStateOfChargePercent(),
            effectiveDistance,
            safetyBufferRatio,
            minimumReserveSocPercent);
    }

    public BigDecimal getSafetyBufferRatio() {
        return safetyBufferRatio;
    }

    public BigDecimal getMinimumReserveSocPercent() {
        return minimumReserveSocPercent;
    }
}
