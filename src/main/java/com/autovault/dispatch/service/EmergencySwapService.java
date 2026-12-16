package com.autovault.dispatch.service;

import com.autovault.contracts.domain.FleetContract;
import com.autovault.contracts.domain.SlaTier;
import com.autovault.contracts.service.ContractService;
import com.autovault.dispatch.domain.SwapIncidentReason;
import com.autovault.dispatch.domain.TripReservation;
import com.autovault.dispatch.domain.TripStatus;
import com.autovault.dispatch.domain.VehicleSwapRecord;
import com.autovault.dispatch.repository.TripReservationRepository;
import com.autovault.dispatch.repository.VehicleSwapRecordRepository;
import com.autovault.inventory.domain.Vehicle;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.inventory.domain.VehicleLifecycleState;
import com.autovault.inventory.service.VehicleInventoryService;
import com.autovault.maintenance.api.dto.CreateWorkOrderRequest;
import com.autovault.maintenance.domain.WorkOrder;
import com.autovault.maintenance.domain.WorkOrderType;
import com.autovault.maintenance.service.MaintenanceService;
import com.autovault.shared.domain.TimeWindow;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import com.autovault.shared.exception.InvalidStateTransitionException;
import com.autovault.telemetry.domain.VehicleTelemetrySnapshot;
import com.autovault.telemetry.service.TelemetryIngestionService;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EmergencySwapService {

    /**
     * Deterministic 4-key comparator for ranking eligible emergency swap replacements:
     * 1. Class tier delta ascending (exact booked class match first, then minimal upward SLA upgrade)
     * 2. Battery State-of-Charge percent descending (highest charge readiness first)
     * 3. Current odometer km ascending (lowest wear vehicle first)
     * 4. VIN lexicographical ascending (deterministic tie-breaker)
     */
    public static final Comparator<SwapCandidate> CANDIDATE_COMPARATOR =
        Comparator.comparingInt(SwapCandidate::classTierDelta)
            .thenComparing(SwapCandidate::stateOfChargePercent, Comparator.reverseOrder())
            .thenComparing(SwapCandidate::currentOdometerKm)
            .thenComparing(SwapCandidate::vin);

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private final DispatchService dispatchService;
    private final TripReservationRepository reservationRepository;
    private final VehicleSwapRecordRepository swapRecordRepository;
    private final VehicleInventoryService inventoryService;
    private final ContractService contractService;
    private final TelemetryIngestionService telemetryService;
    private final MaintenanceService maintenanceService;

    public EmergencySwapService(
            DispatchService dispatchService,
            TripReservationRepository reservationRepository,
            VehicleSwapRecordRepository swapRecordRepository,
            VehicleInventoryService inventoryService,
            ContractService contractService,
            TelemetryIngestionService telemetryService,
            MaintenanceService maintenanceService) {
        this.dispatchService = dispatchService;
        this.reservationRepository = reservationRepository;
        this.swapRecordRepository = swapRecordRepository;
        this.inventoryService = inventoryService;
        this.contractService = contractService;
        this.telemetryService = telemetryService;
        this.maintenanceService = maintenanceService;
    }

    @Transactional(readOnly = true)
    public List<SwapCandidate> findSwapCandidates(UUID reservationId, BigDecimal currentOdometerKm) {
        TripReservation reservation = dispatchService.getReservation(reservationId);
        if (reservation.getStatus() != TripStatus.DISPATCHED) {
            throw new DomainRuleViolationException(
                "Swap candidates can only be queried for DISPATCHED reservations (current status: %s)"
                    .formatted(reservation.getStatus()));
        }
        Vehicle outgoingVehicle = inventoryService.getByVin(reservation.getVin());
        BigDecimal currentLegDrivenKm = BigDecimal.ZERO;
        if (currentOdometerKm != null) {
            BigDecimal legStart = reservation.effectiveCurrentLegStartOdometerKm();
            if (currentOdometerKm.compareTo(legStart) < 0) {
                throw new DomainRuleViolationException(
                    "Current odometer (%s km) cannot be less than current leg start odometer (%s km)"
                        .formatted(currentOdometerKm, legStart));
            }
            currentLegDrivenKm = currentOdometerKm.subtract(legStart);
        }
        BigDecimal remainingDistanceKm = reservation.remainingPlannedDistanceKm(currentLegDrivenKm);
        return findEligibleCandidates(reservation, outgoingVehicle, remainingDistanceKm, Instant.now());
    }

    @Transactional(readOnly = true)
    public List<VehicleSwapRecord> listSwapHistory(UUID reservationId) {
        dispatchService.getReservation(reservationId);
        return swapRecordRepository.findByReservationIdOrderBySwapSequenceAsc(reservationId);
    }

    @Transactional
    public VehicleSwapRecord swapActiveVehicle(UUID reservationId, SwapVehicleRequest request) {
        if (request == null) {
            throw new DomainRuleViolationException("Swap vehicle request payload is required");
        }
        if (request.incidentReason() == null) {
            throw new DomainRuleViolationException("Swap incident reason is required");
        }
        if (request.outgoingIncidentOdometerKm() == null) {
            throw new DomainRuleViolationException("Outgoing incident odometer km is required");
        }

        TripReservation reservation = dispatchService.getReservation(reservationId);
        if (reservation.getStatus() != TripStatus.DISPATCHED) {
            throw new DomainRuleViolationException(
                "Emergency vehicle swap is only allowed for DISPATCHED reservations (current status: %s)"
                    .formatted(reservation.getStatus()));
        }

        long persistedSwaps = swapRecordRepository.countByReservationId(reservationId);
        if (reservation.getSwapCount() >= TripReservation.MAX_SWAPS_PER_RESERVATION
                || persistedSwaps >= TripReservation.MAX_SWAPS_PER_RESERVATION) {
            throw new DomainRuleViolationException(
                "Maximum of %d emergency vehicle swaps per reservation reached for reservation %s"
                    .formatted(TripReservation.MAX_SWAPS_PER_RESERVATION, reservationId));
        }

        BigDecimal damageCharge = validateDamageCharge(request.incidentReason(), request.damageChargeAmount());
        Instant effectiveSwappedAt = request.swappedAt() != null ? request.swappedAt() : Instant.now();

        Vehicle outgoingVehicle = inventoryService.getByVin(reservation.getVin());
        Vin outgoingVin = outgoingVehicle.getVin();
        VehicleClass outgoingClass = outgoingVehicle.getVehicleClass();
        BigDecimal outgoingLegStart = reservation.effectiveCurrentLegStartOdometerKm();
        BigDecimal outgoingIncidentOdometer = request.outgoingIncidentOdometerKm().setScale(2, RoundingMode.HALF_UP);

        if (outgoingIncidentOdometer.compareTo(outgoingLegStart) < 0) {
            throw new DomainRuleViolationException(
                "Outgoing incident odometer (%s km) cannot be less than current leg start odometer (%s km)"
                    .formatted(outgoingIncidentOdometer, outgoingLegStart));
        }
        if (outgoingIncidentOdometer.compareTo(outgoingVehicle.getCurrentOdometerKm()) < 0) {
            throw new DomainRuleViolationException(
                "Outgoing incident odometer (%s km) cannot be less than recorded vehicle odometer (%s km)"
                    .formatted(outgoingIncidentOdometer, outgoingVehicle.getCurrentOdometerKm()));
        }

        BigDecimal currentLegDrivenKm = outgoingIncidentOdometer.subtract(outgoingLegStart);
        BigDecimal remainingDistanceKm = reservation.remainingPlannedDistanceKm(currentLegDrivenKm);
        VehicleClass bookedClass = reservation.getOriginalVehicleClass() != null
            ? reservation.getOriginalVehicleClass()
            : outgoingClass;
        FleetContract contract = contractService.getByContractNumber(reservation.getContractNumber());
        TimeWindow remainingWindow = computeRemainingTripWindow(reservation, effectiveSwappedAt);

        List<SwapCandidate> eligibleCandidates = findEligibleCandidates(
            reservation, outgoingVehicle, remainingDistanceKm, effectiveSwappedAt);

        SwapCandidate selectedCandidate = selectReplacementCandidate(
            request.preferredReplacementVin(),
            outgoingVin,
            contract,
            bookedClass,
            remainingDistanceKm,
            remainingWindow,
            reservation.getId(),
            eligibleCandidates);

        Vin incomingVin = Vin.of(selectedCandidate.vin());
        Vehicle incomingVehicle = inventoryService.getByVin(incomingVin);
        BigDecimal incomingStartOdometer = incomingVehicle.getCurrentOdometerKm();

        // 1. Synchronize outgoing vehicle odometer and place on maintenance hold
        inventoryService.synchronizeOdometer(outgoingVin, outgoingIncidentOdometer);
        String holdReason = "Emergency swap (%s) for reservation %s"
            .formatted(request.incidentReason(), reservationId);
        placeOutgoingVehicleOnMaintenanceHold(outgoingVin, holdReason);

        // 2. Open maintenance work order linked to reservation for audit & damage billing
        String workOrderDescription = buildWorkOrderDescription(
            request.incidentReason(), reservationId, request.notes());
        WorkOrder workOrder = maintenanceService.createWorkOrder(new CreateWorkOrderRequest(
            outgoingVin.value(),
            resolveWorkOrderType(request.incidentReason()),
            damageCharge,
            reservationId,
            workOrderDescription));

        // 3. Transition incoming replacement vehicle to IN_TRANSIT
        if (incomingVehicle.getStatus() == VehicleLifecycleState.AVAILABLE) {
            inventoryService.transitionState(incomingVin, VehicleLifecycleState.RESERVED, null);
        }
        inventoryService.transitionState(incomingVin, VehicleLifecycleState.IN_TRANSIT, null);

        // 4. Update reservation active VIN, leg start odometer, cumulative mileage, and swap counter
        BigDecimal recordedLegDrivenKm = reservation.applyEmergencySwap(
            incomingVin,
            outgoingIncidentOdometer,
            incomingStartOdometer,
            effectiveSwappedAt);
        reservationRepository.save(reservation);

        // 5. Persist immutable swap audit record
        VehicleSwapRecord swapRecord = new VehicleSwapRecord(
            reservationId,
            reservation.getSwapCount(),
            outgoingVin,
            incomingVin,
            outgoingClass,
            incomingVehicle.getVehicleClass(),
            outgoingLegStart,
            outgoingIncidentOdometer,
            recordedLegDrivenKm,
            incomingStartOdometer,
            request.incidentReason(),
            selectedCandidate.slaUpgradeRequired(),
            workOrder.getId(),
            request.notes(),
            effectiveSwappedAt);
        return swapRecordRepository.save(swapRecord);
    }

    public static boolean isClassEligibleForSwap(
            FleetContract contract, VehicleClass bookedClass, VehicleClass candidateClass) {
        if (contract == null || bookedClass == null || candidateClass == null) {
            return false;
        }
        int bookedRank = classTierRank(bookedClass);
        int candidateRank = classTierRank(candidateClass);
        if (candidateRank < bookedRank) {
            return false;
        }
        if (contract.getSlaTier() == SlaTier.STANDARD) {
            return contract.getAllowedVehicleClasses().contains(candidateClass);
        }
        // PRIORITY and DEDICATED permit exact booked class, contract-permitted classes, and upward auto-upgrade
        return candidateClass == bookedClass
            || contract.getAllowedVehicleClasses().contains(candidateClass)
            || candidateRank > bookedRank;
    }

    public static int classTierRank(VehicleClass vehicleClass) {
        return switch (vehicleClass.name()) {
            case "COMPACT" -> 1;
            case "SEDAN" -> 2;
            case "SUV" -> 3;
            case "CARGO_VAN", "VAN" -> 4;
            case "BOX_TRUCK", "HEAVY_TRUCK", "TRUCK" -> 5;
            case "LUXURY", "EXECUTIVE" -> 6;
            default -> vehicleClass.ordinal() + 1;
        };
    }

    private List<SwapCandidate> findEligibleCandidates(
            TripReservation reservation,
            Vehicle outgoingVehicle,
            BigDecimal remainingDistanceKm,
            Instant referenceTime) {
        FleetContract contract = contractService.getByContractNumber(reservation.getContractNumber());
        VehicleClass bookedClass = reservation.getOriginalVehicleClass() != null
            ? reservation.getOriginalVehicleClass()
            : outgoingVehicle.getVehicleClass();
        int bookedRank = classTierRank(bookedClass);
        TimeWindow remainingWindow = computeRemainingTripWindow(reservation, referenceTime);

        return inventoryService.listVehicles(null, null).stream()
            .filter(candidate -> !candidate.getVin().equals(outgoingVehicle.getVin()))
            .filter(candidate -> candidate.getStatus() == VehicleLifecycleState.AVAILABLE)
            .filter(candidate -> isClassEligibleForSwap(contract, bookedClass, candidate.getVehicleClass()))
            .filter(candidate -> !dispatchService.hasOverlappingReservations(
                candidate.getVin(), remainingWindow, reservation.getId()))
            .filter(candidate -> isMaintenanceEligible(candidate, remainingDistanceKm))
            .map(candidate -> toEligibleSwapCandidate(candidate, bookedRank, remainingDistanceKm))
            .flatMap(Optional::stream)
            .sorted(CANDIDATE_COMPARATOR)
            .toList();
    }

    private Optional<SwapCandidate> toEligibleSwapCandidate(
            Vehicle candidate, int bookedRank, BigDecimal remainingDistanceKm) {
        Optional<VehicleTelemetrySnapshot> snapshotOpt = telemetryService.findLatestSnapshot(candidate.getVin());
        if (snapshotOpt.isEmpty()) {
            return Optional.empty();
        }
        if (!dispatchService.hasSufficientBatteryRange(candidate, remainingDistanceKm)) {
            return Optional.empty();
        }
        VehicleTelemetrySnapshot snapshot = snapshotOpt.get();
        BigDecimal socPercent = snapshot.getStateOfChargePercent();
        BigDecimal estimatedRangeKm = candidate.getBatteryCapacityKwh()
            .multiply(candidate.getEfficiencyKmPerKwh())
            .multiply(socPercent)
            .divide(ONE_HUNDRED, 2, RoundingMode.HALF_UP);
        int classTierDelta = classTierRank(candidate.getVehicleClass()) - bookedRank;
        boolean slaUpgradeRequired = classTierDelta > 0;
        return Optional.of(new SwapCandidate(
            candidate.getVin().value(),
            candidate.getModel(),
            candidate.getVehicleClass(),
            classTierDelta,
            slaUpgradeRequired,
            socPercent.setScale(2, RoundingMode.HALF_UP),
            estimatedRangeKm,
            candidate.getCurrentOdometerKm().setScale(2, RoundingMode.HALF_UP)));
    }

    private SwapCandidate selectReplacementCandidate(
            String preferredReplacementVin,
            Vin outgoingVin,
            FleetContract contract,
            VehicleClass bookedClass,
            BigDecimal remainingDistanceKm,
            TimeWindow remainingWindow,
            UUID reservationId,
            List<SwapCandidate> eligibleCandidates) {
        if (preferredReplacementVin == null || preferredReplacementVin.isBlank()) {
            if (eligibleCandidates.isEmpty()) {
                throw new DomainRuleViolationException(
                    "No eligible replacement vehicle available for emergency swap on reservation " + reservationId);
            }
            return eligibleCandidates.get(0);
        }
        Vin requestedVin = Vin.of(preferredReplacementVin);
        if (requestedVin.equals(outgoingVin)) {
            throw new DomainRuleViolationException(
                "Preferred replacement VIN %s must differ from currently active VIN".formatted(requestedVin));
        }
        Vehicle requestedVehicle = inventoryService.getByVin(requestedVin);
        Optional<SwapCandidate> matched = eligibleCandidates.stream()
            .filter(candidate -> candidate.vin().equals(requestedVin.value()))
            .findFirst();
        if (matched.isPresent()) {
            return matched.get();
        }
        throw diagnoseIneligibility(
            requestedVehicle, contract, bookedClass, remainingDistanceKm, remainingWindow, reservationId);
    }

    private DomainRuleViolationException diagnoseIneligibility(
            Vehicle candidate,
            FleetContract contract,
            VehicleClass bookedClass,
            BigDecimal remainingDistanceKm,
            TimeWindow remainingWindow,
            UUID reservationId) {
        if (candidate.getStatus() != VehicleLifecycleState.AVAILABLE) {
            return new DomainRuleViolationException(
                "Replacement vehicle %s is not AVAILABLE (current state: %s)"
                    .formatted(candidate.getVin(), candidate.getStatus()));
        }
        if (!isClassEligibleForSwap(contract, bookedClass, candidate.getVehicleClass())) {
            return new DomainRuleViolationException(
                "Replacement vehicle %s class %s is not permitted for booked class %s under %s SLA tier"
                    .formatted(
                        candidate.getVin(),
                        candidate.getVehicleClass(),
                        bookedClass,
                        contract.getSlaTier()));
        }
        if (dispatchService.hasOverlappingReservations(candidate.getVin(), remainingWindow, reservationId)) {
            return new DomainRuleViolationException(
                "Replacement vehicle %s has an overlapping reservation during remaining trip window"
                    .formatted(candidate.getVin()));
        }
        try {
            maintenanceService.assertDispatchEligible(candidate, remainingDistanceKm);
        } catch (DomainRuleViolationException | InvalidStateTransitionException ex) {
            return new DomainRuleViolationException(
                "Replacement vehicle %s is not maintenance eligible: %s"
                    .formatted(candidate.getVin(), ex.getMessage()));
        }
        try {
            dispatchService.assertSufficientBatteryRange(candidate, remainingDistanceKm);
        } catch (DomainRuleViolationException ex) {
            return ex;
        }
        return new DomainRuleViolationException(
            "Replacement vehicle %s is not eligible for emergency swap".formatted(candidate.getVin()));
    }

    private boolean isMaintenanceEligible(Vehicle candidate, BigDecimal remainingDistanceKm) {
        try {
            maintenanceService.assertDispatchEligible(candidate, remainingDistanceKm);
            return true;
        } catch (DomainRuleViolationException | InvalidStateTransitionException ex) {
            return false;
        }
    }

    private void placeOutgoingVehicleOnMaintenanceHold(Vin outgoingVin, String holdReason) {
        Vehicle current = inventoryService.getByVin(outgoingVin);
        if (current.getStatus() == VehicleLifecycleState.MAINTENANCE_HOLD) {
            return;
        }
        try {
            inventoryService.placeOnMaintenanceHold(outgoingVin, holdReason);
        } catch (InvalidStateTransitionException ex) {
            inventoryService.transitionState(outgoingVin, VehicleLifecycleState.AVAILABLE, null);
            inventoryService.placeOnMaintenanceHold(outgoingVin, holdReason);
        }
    }

    private static BigDecimal validateDamageCharge(SwapIncidentReason reason, BigDecimal damageChargeAmount) {
        if (damageChargeAmount == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        if (damageChargeAmount.compareTo(BigDecimal.ZERO) < 0) {
            throw new DomainRuleViolationException("Damage charge amount cannot be negative");
        }
        if (damageChargeAmount.compareTo(BigDecimal.ZERO) > 0 && reason != SwapIncidentReason.DRIVER_DAMAGE) {
            throw new DomainRuleViolationException(
                "Customer damage charge can only be assessed when swap incident reason is DRIVER_DAMAGE");
        }
        return damageChargeAmount.setScale(2, RoundingMode.HALF_UP);
    }

    private static TimeWindow computeRemainingTripWindow(TripReservation reservation, Instant referenceTime) {
        TimeWindow planned = reservation.getPlannedWindow();
        Instant now = referenceTime != null ? referenceTime : Instant.now();
        if (!now.isAfter(planned.start())) {
            return planned;
        }
        if (now.isBefore(planned.end())) {
            return TimeWindow.between(now, planned.end());
        }
        return TimeWindow.between(now, now.plusSeconds(3600));
    }

    private static String buildWorkOrderDescription(
            SwapIncidentReason reason, UUID reservationId, String notes) {
        String base = "Emergency roadside swap [%s] for reservation %s".formatted(reason, reservationId);
        if (notes != null && !notes.isBlank()) {
            return base + " - " + notes.trim();
        }
        return base;
    }

    private static WorkOrderType resolveWorkOrderType(SwapIncidentReason reason) {
        if (reason == SwapIncidentReason.DRIVER_DAMAGE) {
            return WorkOrderType.POST_TRIP_DAMAGE;
        }
        List<String> preferred = switch (reason) {
            case MECHANICAL_FAULT -> List.of("DIAGNOSTIC_FAULT", "CORRECTIVE", "PREVENTIVE_SERVICE");
            case BATTERY_DEPLETION -> List.of("DIAGNOSTIC_FAULT", "TELEMETRY_FAULT", "PREVENTIVE_SERVICE");
            case THERMAL_ALERT -> List.of("THERMAL_INSPECTION", "DIAGNOSTIC_FAULT", "PREVENTIVE_SERVICE");
            case DRIVER_DAMAGE -> List.of("POST_TRIP_DAMAGE");
        };
        for (String name : preferred) {
            for (WorkOrderType type : WorkOrderType.values()) {
                if (type.name().equals(name)) {
                    return type;
                }
            }
        }
        return WorkOrderType.values()[0];
    }

    public record SwapVehicleRequest(
        @NotNull SwapIncidentReason incidentReason,
        @NotNull @PositiveOrZero BigDecimal outgoingIncidentOdometerKm,
        String preferredReplacementVin,
        @PositiveOrZero BigDecimal damageChargeAmount,
        String notes,
        Instant swappedAt
    ) {
    }

    public record SwapCandidate(
        String vin,
        String model,
        VehicleClass vehicleClass,
        int classTierDelta,
        boolean slaUpgradeRequired,
        BigDecimal stateOfChargePercent,
        BigDecimal estimatedRangeKm,
        BigDecimal currentOdometerKm
    ) {
    }
}
