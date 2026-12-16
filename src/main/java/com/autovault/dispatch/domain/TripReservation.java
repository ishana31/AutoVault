package com.autovault.dispatch.domain;

import com.autovault.inventory.domain.VehicleClass;
import com.autovault.shared.domain.TimeWindow;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "trip_reservations",
    indexes = {
        @Index(name = "idx_trip_reservations_vin_status", columnList = "vin,status"),
        @Index(name = "idx_trip_reservations_contract", columnList = "contract_number")
    }
)
public class TripReservation {

    public static final int MAX_SWAPS_PER_RESERVATION = 2;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "contract_number", nullable = false, length = 48)
    private String contractNumber;

    @Column(name = "vin", nullable = false, length = 17)
    private Vin vin;

    @Enumerated(EnumType.STRING)
    @Column(name = "original_vehicle_class", length = 24)
    private VehicleClass originalVehicleClass;

    @Column(name = "driver_id", nullable = false, length = 64)
    private String driverId;

    @Column(name = "planned_start", nullable = false)
    private Instant plannedStart;

    @Column(name = "planned_end", nullable = false)
    private Instant plannedEnd;

    @Column(name = "planned_distance_km", nullable = false, precision = 10, scale = 2)
    private BigDecimal plannedDistanceKm;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private TripStatus status;

    @Column(name = "dispatched_at")
    private Instant dispatchedAt;

    @Column(name = "start_odometer_km", precision = 12, scale = 2)
    private BigDecimal startOdometerKm;

    @Column(name = "current_leg_start_odometer_km", precision = 12, scale = 2)
    private BigDecimal currentLegStartOdometerKm;

    @Column(name = "accumulated_swapped_km", nullable = false, precision = 12, scale = 2)
    private BigDecimal accumulatedSwappedKm = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    @Column(name = "swap_count", nullable = false)
    private int swapCount;

    @Column(name = "end_odometer_km", precision = 12, scale = 2)
    private BigDecimal endOdometerKm;

    @Column(name = "actual_driven_km", precision = 12, scale = 2)
    private BigDecimal actualDrivenKm;

    @Column(name = "actual_return_at")
    private Instant actualReturnAt;

    @Column(name = "late_return_minutes", nullable = false)
    private long lateReturnMinutes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Version
    private long version;

    protected TripReservation() {
    }

    public TripReservation(
            String contractNumber,
            Vin vin,
            String driverId,
            TimeWindow plannedWindow,
            BigDecimal plannedDistanceKm,
            Instant createdAt) {
        this(contractNumber, vin, null, driverId, plannedWindow, plannedDistanceKm, createdAt);
    }

    public TripReservation(
            String contractNumber,
            Vin vin,
            VehicleClass originalVehicleClass,
            String driverId,
            TimeWindow plannedWindow,
            BigDecimal plannedDistanceKm,
            Instant createdAt) {
        if (contractNumber == null || contractNumber.isBlank()) {
            throw new DomainRuleViolationException("Contract number is required for trip reservation");
        }
        if (vin == null) {
            throw new DomainRuleViolationException("VIN is required for trip reservation");
        }
        if (driverId == null || driverId.isBlank()) {
            throw new DomainRuleViolationException("Driver identifier is required");
        }
        if (plannedWindow == null) {
            throw new DomainRuleViolationException("Planned TimeWindow is required");
        }
        if (plannedDistanceKm == null || plannedDistanceKm.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainRuleViolationException("Planned distance km must be strictly positive");
        }
        this.contractNumber = contractNumber.trim().toUpperCase();
        this.vin = vin;
        this.originalVehicleClass = originalVehicleClass;
        this.driverId = driverId.trim();
        this.plannedStart = plannedWindow.start();
        this.plannedEnd = plannedWindow.end();
        this.plannedDistanceKm = plannedDistanceKm.setScale(2, RoundingMode.HALF_UP);
        this.status = TripStatus.REQUESTED;
        this.accumulatedSwappedKm = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        this.swapCount = 0;
        this.lateReturnMinutes = 0L;
        this.createdAt = createdAt != null ? createdAt : Instant.now();
    }

    public void confirmReservation() {
        this.status.assertTransitionAllowed(TripStatus.RESERVED);
        this.status = TripStatus.RESERVED;
    }

    public void markDispatched(BigDecimal startingOdometerKm, Instant timestamp) {
        this.status.assertTransitionAllowed(TripStatus.DISPATCHED);
        if (startingOdometerKm == null || startingOdometerKm.compareTo(BigDecimal.ZERO) < 0) {
            throw new DomainRuleViolationException("Starting odometer km must not be negative");
        }
        BigDecimal scaledStart = startingOdometerKm.setScale(2, RoundingMode.HALF_UP);
        this.status = TripStatus.DISPATCHED;
        this.startOdometerKm = scaledStart;
        this.currentLegStartOdometerKm = scaledStart;
        this.accumulatedSwappedKm = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        this.swapCount = 0;
        this.dispatchedAt = timestamp != null ? timestamp : Instant.now();
    }

    public BigDecimal applyEmergencySwap(
            Vin replacementVin,
            BigDecimal outgoingIncidentOdometerKm,
            BigDecimal incomingStartOdometerKm,
            Instant swappedAt) {
        if (this.status != TripStatus.DISPATCHED) {
            throw new DomainRuleViolationException(
                "Emergency vehicle swap is only allowed for DISPATCHED reservations (current status: %s)"
                    .formatted(this.status));
        }
        if (this.swapCount >= MAX_SWAPS_PER_RESERVATION) {
            throw new DomainRuleViolationException(
                "Maximum of %d emergency vehicle swaps per reservation reached for reservation %s"
                    .formatted(MAX_SWAPS_PER_RESERVATION, this.id));
        }
        if (replacementVin == null) {
            throw new DomainRuleViolationException("Replacement VIN is required for emergency vehicle swap");
        }
        if (replacementVin.equals(this.vin)) {
            throw new DomainRuleViolationException(
                "Replacement VIN %s must differ from currently active VIN".formatted(replacementVin));
        }
        if (outgoingIncidentOdometerKm == null) {
            throw new DomainRuleViolationException("Outgoing incident odometer km is required for swap");
        }
        if (incomingStartOdometerKm == null || incomingStartOdometerKm.compareTo(BigDecimal.ZERO) < 0) {
            throw new DomainRuleViolationException("Incoming vehicle start odometer km must not be negative");
        }
        BigDecimal legStart = effectiveCurrentLegStartOdometerKm();
        BigDecimal scaledOutgoing = outgoingIncidentOdometerKm.setScale(2, RoundingMode.HALF_UP);
        if (scaledOutgoing.compareTo(legStart) < 0) {
            throw new DomainRuleViolationException(
                "Outgoing incident odometer (%s km) cannot be less than current leg start odometer (%s km)"
                    .formatted(scaledOutgoing, legStart));
        }
        Instant effectiveSwappedAt = swappedAt != null ? swappedAt : Instant.now();
        if (this.dispatchedAt != null && effectiveSwappedAt.isBefore(this.dispatchedAt)) {
            throw new DomainRuleViolationException("Swap timestamp cannot precede dispatch timestamp");
        }
        BigDecimal legDrivenKm = scaledOutgoing.subtract(legStart).setScale(2, RoundingMode.HALF_UP);
        BigDecimal priorKm = this.accumulatedSwappedKm != null
            ? this.accumulatedSwappedKm
            : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        this.accumulatedSwappedKm = priorKm.add(legDrivenKm).setScale(2, RoundingMode.HALF_UP);
        this.vin = replacementVin;
        this.currentLegStartOdometerKm = incomingStartOdometerKm.setScale(2, RoundingMode.HALF_UP);
        this.swapCount++;
        return legDrivenKm;
    }

    public void completeTrip(BigDecimal endingOdometerKm, Instant returnedAt) {
        this.status.assertTransitionAllowed(TripStatus.COMPLETED);
        if (endingOdometerKm == null) {
            throw new DomainRuleViolationException("Ending odometer km is required to complete trip");
        }
        BigDecimal scaledEnd = endingOdometerKm.setScale(2, RoundingMode.HALF_UP);
        BigDecimal legStart = effectiveCurrentLegStartOdometerKm();
        if (scaledEnd.compareTo(legStart) < 0) {
            String label = this.swapCount > 0 ? "current leg start odometer" : "dispatch start odometer";
            throw new DomainRuleViolationException(
                "Ending odometer (%s km) cannot be less than %s (%s km)"
                    .formatted(scaledEnd, label, legStart));
        }
        Instant effectiveReturn = returnedAt != null ? returnedAt : Instant.now();
        if (effectiveReturn.isBefore(this.dispatchedAt)) {
            throw new DomainRuleViolationException("Return timestamp cannot precede dispatch timestamp");
        }
        BigDecimal finalLegKm = scaledEnd.subtract(legStart).setScale(2, RoundingMode.HALF_UP);
        BigDecimal priorKm = this.accumulatedSwappedKm != null
            ? this.accumulatedSwappedKm
            : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        this.status = TripStatus.COMPLETED;
        this.endOdometerKm = scaledEnd;
        this.actualDrivenKm = priorKm.add(finalLegKm).setScale(2, RoundingMode.HALF_UP);
        this.actualReturnAt = effectiveReturn;
        this.lateReturnMinutes = getPlannedWindow().lateReturnMinutes(effectiveReturn);
    }

    public void cancel() {
        this.status.assertTransitionAllowed(TripStatus.CANCELLED);
        this.status = TripStatus.CANCELLED;
    }

    public long effectiveBillableHoursCeiling() {
        Instant effectiveEnd = (actualReturnAt != null && actualReturnAt.isAfter(plannedEnd))
            ? actualReturnAt
            : plannedEnd;
        return TimeWindow.between(plannedStart, effectiveEnd).durationHoursCeiling();
    }

    public TimeWindow getPlannedWindow() {
        return TimeWindow.between(plannedStart, plannedEnd);
    }

    public UUID getId() {
        return id;
    }

    public String getContractNumber() {
        return contractNumber;
    }

    public Vin getVin() {
        return vin;
    }

    public VehicleClass getOriginalVehicleClass() {
        return originalVehicleClass;
    }

    public String getDriverId() {
        return driverId;
    }

    public BigDecimal getPlannedDistanceKm() {
        return plannedDistanceKm;
    }

    public TripStatus getStatus() {
        return status;
    }

    public Instant getDispatchedAt() {
        return dispatchedAt;
    }

    public BigDecimal getStartOdometerKm() {
        return startOdometerKm;
    }

    public BigDecimal getCurrentLegStartOdometerKm() {
        return currentLegStartOdometerKm;
    }

    public BigDecimal effectiveCurrentLegStartOdometerKm() {
        return currentLegStartOdometerKm != null ? currentLegStartOdometerKm : startOdometerKm;
    }

    public BigDecimal getAccumulatedSwappedKm() {
        return accumulatedSwappedKm;
    }

    public int getSwapCount() {
        return swapCount;
    }

    public BigDecimal remainingPlannedDistanceKm() {
        return remainingPlannedDistanceKm(BigDecimal.ZERO);
    }

    public BigDecimal remainingPlannedDistanceKm(BigDecimal currentLegDrivenKm) {
        BigDecimal priorKm = this.accumulatedSwappedKm != null ? this.accumulatedSwappedKm : BigDecimal.ZERO;
        BigDecimal additionalKm = currentLegDrivenKm != null && currentLegDrivenKm.compareTo(BigDecimal.ZERO) > 0
            ? currentLegDrivenKm
            : BigDecimal.ZERO;
        BigDecimal remaining = this.plannedDistanceKm.subtract(priorKm.add(additionalKm));
        return remaining.compareTo(BigDecimal.ZERO) > 0
            ? remaining.setScale(2, RoundingMode.HALF_UP)
            : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    public BigDecimal getEndOdometerKm() {
        return endOdometerKm;
    }

    public BigDecimal getActualDrivenKm() {
        return actualDrivenKm;
    }

    public Instant getActualReturnAt() {
        return actualReturnAt;
    }

    public long getLateReturnMinutes() {
        return lateReturnMinutes;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
