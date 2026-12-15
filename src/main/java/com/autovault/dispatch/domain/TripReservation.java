package com.autovault.dispatch.domain;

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

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "contract_number", nullable = false, length = 48)
    private String contractNumber;

    @Column(name = "vin", nullable = false, length = 17)
    private Vin vin;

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
        this.driverId = driverId.trim();
        this.plannedStart = plannedWindow.start();
        this.plannedEnd = plannedWindow.end();
        this.plannedDistanceKm = plannedDistanceKm.setScale(2, RoundingMode.HALF_UP);
        this.status = TripStatus.REQUESTED;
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
        this.status = TripStatus.DISPATCHED;
        this.startOdometerKm = startingOdometerKm.setScale(2, RoundingMode.HALF_UP);
        this.dispatchedAt = timestamp != null ? timestamp : Instant.now();
    }

    public void completeTrip(BigDecimal endingOdometerKm, Instant returnedAt) {
        this.status.assertTransitionAllowed(TripStatus.COMPLETED);
        if (endingOdometerKm == null) {
            throw new DomainRuleViolationException("Ending odometer km is required to complete trip");
        }
        BigDecimal scaledEnd = endingOdometerKm.setScale(2, RoundingMode.HALF_UP);
        if (scaledEnd.compareTo(this.startOdometerKm) < 0) {
            throw new DomainRuleViolationException(
                "Ending odometer (%s km) cannot be less than dispatch start odometer (%s km)"
                    .formatted(scaledEnd, this.startOdometerKm));
        }
        Instant effectiveReturn = returnedAt != null ? returnedAt : Instant.now();
        if (effectiveReturn.isBefore(this.dispatchedAt)) {
            throw new DomainRuleViolationException("Return timestamp cannot precede dispatch timestamp");
        }
        this.status = TripStatus.COMPLETED;
        this.endOdometerKm = scaledEnd;
        this.actualDrivenKm = scaledEnd.subtract(this.startOdometerKm).setScale(2, RoundingMode.HALF_UP);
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
