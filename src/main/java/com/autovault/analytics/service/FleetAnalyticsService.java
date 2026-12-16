package com.autovault.analytics.service;

import com.autovault.dispatch.domain.TripReservation;
import com.autovault.dispatch.domain.TripStatus;
import com.autovault.dispatch.repository.TripReservationRepository;
import com.autovault.dispatch.repository.VehicleSwapRecordRepository;
import com.autovault.inventory.domain.Vehicle;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.inventory.domain.VehicleLifecycleState;
import com.autovault.inventory.service.VehicleInventoryService;
import com.autovault.maintenance.service.MaintenanceService;
import com.autovault.shared.exception.DomainRuleViolationException;
import com.autovault.shared.exception.InvalidStateTransitionException;
import com.autovault.telemetry.domain.VehicleTelemetrySnapshot;
import com.autovault.telemetry.service.TelemetryIngestionService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FleetAnalyticsService {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private final VehicleInventoryService inventoryService;
    private final TelemetryIngestionService telemetryService;
    private final MaintenanceService maintenanceService;
    private final TripReservationRepository reservationRepository;
    private final VehicleSwapRecordRepository swapRecordRepository;
    private final BigDecimal minimumReserveSocPercent;

    public FleetAnalyticsService(
            VehicleInventoryService inventoryService,
            TelemetryIngestionService telemetryService,
            MaintenanceService maintenanceService,
            TripReservationRepository reservationRepository,
            VehicleSwapRecordRepository swapRecordRepository,
            @Value("${autovault.dispatch.minimum-reserve-soc-percent:15.0}") BigDecimal minimumReserveSocPercent) {
        this.inventoryService = inventoryService;
        this.telemetryService = telemetryService;
        this.maintenanceService = maintenanceService;
        this.reservationRepository = reservationRepository;
        this.swapRecordRepository = swapRecordRepository;
        this.minimumReserveSocPercent = minimumReserveSocPercent;
    }

    @Transactional(readOnly = true)
    public FleetReadinessSnapshot computeReadinessSnapshot() {
        List<Vehicle> vehicles = inventoryService.listVehicles(null, null);
        Map<VehicleLifecycleState, Long> stateBreakdown = new EnumMap<>(VehicleLifecycleState.class);
        for (VehicleLifecycleState state : VehicleLifecycleState.values()) {
            stateBreakdown.put(state, 0L);
        }

        Map<VehicleClass, ClassAccumulator> classAccumulators = new EnumMap<>(VehicleClass.class);
        int dispatchReadyVehicles = 0;
        int vehiclesWithTelemetry = 0;
        int lowBatteryVehicles = 0;
        int vehiclesOnMaintenanceHold = 0;
        int vehiclesWithActiveSafetyRecall = 0;
        BigDecimal totalSocSum = BigDecimal.ZERO;

        for (Vehicle vehicle : vehicles) {
            VehicleLifecycleState state = vehicle.getStatus();
            stateBreakdown.merge(state, 1L, Long::sum);
            if (state == VehicleLifecycleState.MAINTENANCE_HOLD) {
                vehiclesOnMaintenanceHold++;
            }

            boolean hasRecall = maintenanceService.hasActiveSafetyRecall(vehicle.getVin(), vehicle.getModel());
            if (hasRecall) {
                vehiclesWithActiveSafetyRecall++;
            }

            Optional<VehicleTelemetrySnapshot> snapshotOpt = telemetryService.findLatestSnapshot(vehicle.getVin());
            BigDecimal socPercent = null;
            if (snapshotOpt.isPresent()) {
                socPercent = snapshotOpt.get().getStateOfChargePercent();
                vehiclesWithTelemetry++;
                totalSocSum = totalSocSum.add(socPercent);
                if (socPercent.compareTo(minimumReserveSocPercent) < 0) {
                    lowBatteryVehicles++;
                }
            }

            boolean dispatchReady = isDispatchReady(vehicle, hasRecall, socPercent);
            if (dispatchReady) {
                dispatchReadyVehicles++;
            }

            ClassAccumulator accumulator = classAccumulators.computeIfAbsent(
                vehicle.getVehicleClass(), ignored -> new ClassAccumulator());
            accumulator.record(state, dispatchReady, socPercent);
        }

        List<TripReservation> reservations = reservationRepository.findAll();
        int activeTripsCount = 0;
        int reservedTripsCount = 0;
        for (TripReservation reservation : reservations) {
            if (reservation.getStatus() == TripStatus.DISPATCHED) {
                activeTripsCount++;
            } else if (reservation.getStatus() == TripStatus.RESERVED) {
                reservedTripsCount++;
            }
        }

        int activeChargingVehiclesCount = stateBreakdown
            .getOrDefault(VehicleLifecycleState.CHARGING, 0L)
            .intValue();
        long totalEmergencySwapsRecorded = swapRecordRepository.count();

        int totalVehicles = vehicles.size();
        BigDecimal fleetReadinessPercent = computePercentage(dispatchReadyVehicles, totalVehicles);
        BigDecimal averageSoc = vehiclesWithTelemetry > 0
            ? totalSocSum.divide(BigDecimal.valueOf(vehiclesWithTelemetry), 2, RoundingMode.HALF_UP)
            : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        List<VehicleClassReadiness> classBreakdown = classAccumulators.entrySet().stream()
            .sorted(Comparator.comparingInt(entry -> entry.getKey().ordinal()))
            .map(entry -> entry.getValue().toReadiness(entry.getKey()))
            .toList();

        return new FleetReadinessSnapshot(
            Instant.now(),
            totalVehicles,
            dispatchReadyVehicles,
            fleetReadinessPercent,
            averageSoc,
            stateBreakdown,
            vehiclesWithTelemetry,
            lowBatteryVehicles,
            vehiclesOnMaintenanceHold,
            vehiclesWithActiveSafetyRecall,
            activeTripsCount,
            reservedTripsCount,
            activeChargingVehiclesCount,
            totalEmergencySwapsRecorded,
            classBreakdown);
    }

    private boolean isDispatchReady(Vehicle vehicle, boolean hasRecall, BigDecimal socPercent) {
        if (vehicle.getStatus() != VehicleLifecycleState.AVAILABLE || hasRecall || socPercent == null) {
            return false;
        }
        if (socPercent.compareTo(minimumReserveSocPercent) < 0) {
            return false;
        }
        try {
            maintenanceService.assertDispatchEligible(vehicle, BigDecimal.ZERO);
            return true;
        } catch (DomainRuleViolationException | InvalidStateTransitionException ex) {
            return false;
        }
    }

    private static BigDecimal computePercentage(int numerator, int denominator) {
        if (denominator <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return BigDecimal.valueOf(numerator)
            .multiply(ONE_HUNDRED)
            .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }

    private static final class ClassAccumulator {
        private int total;
        private int available;
        private int inTransit;
        private int charging;
        private int maintenanceHold;
        private int dispatchReady;
        private int telemetryCount;
        private BigDecimal socSum = BigDecimal.ZERO;

        void record(VehicleLifecycleState state, boolean ready, BigDecimal socPercent) {
            this.total++;
            if (state == VehicleLifecycleState.AVAILABLE) {
                this.available++;
            } else if (state == VehicleLifecycleState.IN_TRANSIT) {
                this.inTransit++;
            } else if (state == VehicleLifecycleState.CHARGING) {
                this.charging++;
            } else if (state == VehicleLifecycleState.MAINTENANCE_HOLD) {
                this.maintenanceHold++;
            }
            if (ready) {
                this.dispatchReady++;
            }
            if (socPercent != null) {
                this.telemetryCount++;
                this.socSum = this.socSum.add(socPercent);
            }
        }

        VehicleClassReadiness toReadiness(VehicleClass vehicleClass) {
            BigDecimal avgSoc = telemetryCount > 0
                ? socSum.divide(BigDecimal.valueOf(telemetryCount), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            return new VehicleClassReadiness(
                vehicleClass,
                total,
                available,
                inTransit,
                charging,
                maintenanceHold,
                dispatchReady,
                computePercentage(dispatchReady, total),
                avgSoc);
        }
    }

    public record FleetReadinessSnapshot(
        Instant generatedAt,
        int totalVehicles,
        int dispatchReadyVehicles,
        BigDecimal fleetReadinessPercent,
        BigDecimal averageStateOfChargePercent,
        Map<VehicleLifecycleState, Long> stateBreakdown,
        int vehiclesWithTelemetry,
        int lowBatteryVehicles,
        int vehiclesOnMaintenanceHold,
        int vehiclesWithActiveSafetyRecall,
        int activeTripsCount,
        int reservedTripsCount,
        int activeChargingVehiclesCount,
        long totalEmergencySwapsRecorded,
        List<VehicleClassReadiness> classBreakdown
    ) {
    }

    public record VehicleClassReadiness(
        VehicleClass vehicleClass,
        int totalVehicles,
        int availableVehicles,
        int inTransitVehicles,
        int chargingVehicles,
        int maintenanceHoldVehicles,
        int dispatchReadyVehicles,
        BigDecimal readinessPercent,
        BigDecimal averageStateOfChargePercent
    ) {
    }
}
