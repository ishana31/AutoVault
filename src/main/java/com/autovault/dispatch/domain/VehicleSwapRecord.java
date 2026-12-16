package com.autovault.dispatch.domain;

import com.autovault.inventory.domain.VehicleClass;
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
import jakarta.persistence.UniqueConstraint;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "vehicle_swap_records",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_vehicle_swap_reservation_seq",
            columnNames = {"reservation_id", "swap_sequence"})
    },
    indexes = {
        @Index(name = "idx_vehicle_swap_reservation", columnList = "reservation_id,swap_sequence"),
        @Index(name = "idx_vehicle_swap_outgoing_vin", columnList = "outgoing_vin"),
        @Index(name = "idx_vehicle_swap_incoming_vin", columnList = "incoming_vin")
    }
)
public class VehicleSwapRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "reservation_id", nullable = false, updatable = false)
    private UUID reservationId;

    @Column(name = "swap_sequence", nullable = false, updatable = false)
    private int swapSequence;

    @Column(name = "outgoing_vin", nullable = false, length = 17, updatable = false)
    private Vin outgoingVin;

    @Column(name = "incoming_vin", nullable = false, length = 17, updatable = false)
    private Vin incomingVin;

    @Enumerated(EnumType.STRING)
    @Column(name = "outgoing_vehicle_class", nullable = false, length = 24, updatable = false)
    private VehicleClass outgoingVehicleClass;

    @Enumerated(EnumType.STRING)
    @Column(name = "incoming_vehicle_class", nullable = false, length = 24, updatable = false)
    private VehicleClass incomingVehicleClass;

    @Column(name = "outgoing_start_odometer_km", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal outgoingStartOdometerKm;

    @Column(name = "outgoing_incident_odometer_km", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal outgoingIncidentOdometerKm;

    @Column(name = "leg_driven_km", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal legDrivenKm;

    @Column(name = "incoming_start_odometer_km", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal incomingStartOdometerKm;

    @Enumerated(EnumType.STRING)
    @Column(name = "incident_reason", nullable = false, length = 32, updatable = false)
    private SwapIncidentReason incidentReason;

    @Column(name = "sla_upgrade_applied", nullable = false, updatable = false)
    private boolean slaUpgradeApplied;

    @Column(name = "work_order_id", updatable = false)
    private UUID workOrderId;

    @Column(name = "notes", length = 500, updatable = false)
    private String notes;

    @Column(name = "swapped_at", nullable = false, updatable = false)
    private Instant swappedAt;

    protected VehicleSwapRecord() {
    }

    public VehicleSwapRecord(
            UUID reservationId,
            int swapSequence,
            Vin outgoingVin,
            Vin incomingVin,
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
            Instant swappedAt) {
        if (reservationId == null) {
            throw new DomainRuleViolationException("Reservation ID is required for vehicle swap record");
        }
        if (swapSequence < 1 || swapSequence > TripReservation.MAX_SWAPS_PER_RESERVATION) {
            throw new DomainRuleViolationException(
                "Swap sequence must be between 1 and " + TripReservation.MAX_SWAPS_PER_RESERVATION);
        }
        if (outgoingVin == null || incomingVin == null) {
            throw new DomainRuleViolationException("Outgoing and incoming VINs are required for vehicle swap record");
        }
        if (outgoingVin.equals(incomingVin)) {
            throw new DomainRuleViolationException("Replacement VIN must differ from outgoing VIN");
        }
        if (outgoingVehicleClass == null || incomingVehicleClass == null) {
            throw new DomainRuleViolationException("Outgoing and incoming vehicle classes are required");
        }
        if (outgoingStartOdometerKm == null || outgoingIncidentOdometerKm == null
                || legDrivenKm == null || incomingStartOdometerKm == null) {
            throw new DomainRuleViolationException("Odometer readings and leg distance are required");
        }
        if (legDrivenKm.compareTo(BigDecimal.ZERO) < 0) {
            throw new DomainRuleViolationException("Swap leg driven distance cannot be negative");
        }
        if (incidentReason == null) {
            throw new DomainRuleViolationException("Swap incident reason is required");
        }
        this.reservationId = reservationId;
        this.swapSequence = swapSequence;
        this.outgoingVin = outgoingVin;
        this.incomingVin = incomingVin;
        this.outgoingVehicleClass = outgoingVehicleClass;
        this.incomingVehicleClass = incomingVehicleClass;
        this.outgoingStartOdometerKm = outgoingStartOdometerKm.setScale(2, RoundingMode.HALF_UP);
        this.outgoingIncidentOdometerKm = outgoingIncidentOdometerKm.setScale(2, RoundingMode.HALF_UP);
        this.legDrivenKm = legDrivenKm.setScale(2, RoundingMode.HALF_UP);
        this.incomingStartOdometerKm = incomingStartOdometerKm.setScale(2, RoundingMode.HALF_UP);
        this.incidentReason = incidentReason;
        this.slaUpgradeApplied = slaUpgradeApplied;
        this.workOrderId = workOrderId;
        this.notes = notes != null ? notes.trim() : null;
        this.swappedAt = swappedAt != null ? swappedAt : Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getReservationId() {
        return reservationId;
    }

    public int getSwapSequence() {
        return swapSequence;
    }

    public Vin getOutgoingVin() {
        return outgoingVin;
    }

    public Vin getIncomingVin() {
        return incomingVin;
    }

    public VehicleClass getOutgoingVehicleClass() {
        return outgoingVehicleClass;
    }

    public VehicleClass getIncomingVehicleClass() {
        return incomingVehicleClass;
    }

    public BigDecimal getOutgoingStartOdometerKm() {
        return outgoingStartOdometerKm;
    }

    public BigDecimal getOutgoingIncidentOdometerKm() {
        return outgoingIncidentOdometerKm;
    }

    public BigDecimal getLegDrivenKm() {
        return legDrivenKm;
    }

    public BigDecimal getIncomingStartOdometerKm() {
        return incomingStartOdometerKm;
    }

    public SwapIncidentReason getIncidentReason() {
        return incidentReason;
    }

    public boolean isSlaUpgradeApplied() {
        return slaUpgradeApplied;
    }

    public UUID getWorkOrderId() {
        return workOrderId;
    }

    public String getNotes() {
        return notes;
    }

    public Instant getSwappedAt() {
        return swappedAt;
    }
}
