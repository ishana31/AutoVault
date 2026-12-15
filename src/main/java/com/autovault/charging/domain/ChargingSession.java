package com.autovault.charging.domain;

import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "charging_sessions",
    indexes = {
        @Index(name = "idx_charging_sessions_depot_state", columnList = "depot_id,state"),
        @Index(name = "idx_charging_sessions_stall_state", columnList = "stall_id,state"),
        @Index(name = "idx_charging_sessions_trip", columnList = "related_trip_id")
    }
)
public class ChargingSession {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "depot_id", nullable = false)
    private ChargingDepot depot;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "stall_id", nullable = false)
    private ChargerStall stall;

    @Column(name = "vin", nullable = false, updatable = false, length = 17)
    private Vin vin;

    @Column(name = "related_trip_id")
    private UUID relatedTripId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 24)
    private ChargingSessionState state;

    @Column(name = "requested_max_kw", nullable = false, precision = 8, scale = 2)
    private BigDecimal requestedMaxKw;

    @Column(name = "allocated_kw", nullable = false, precision = 8, scale = 2)
    private BigDecimal allocatedKw;

    @Column(name = "energy_delivered_kwh", nullable = false, precision = 10, scale = 2)
    private BigDecimal energyDeliveredKwh;

    @Column(name = "total_idle_minutes", nullable = false)
    private long totalIdleMinutes;

    @Column(name = "billable_idle_minutes", nullable = false)
    private long billableIdleMinutes;

    @Column(name = "plugged_in_at", nullable = false, updatable = false)
    private Instant pluggedInAt;

    @Column(name = "charging_started_at")
    private Instant chargingStartedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Version
    private long version;

    protected ChargingSession() {
    }

    public ChargingSession(
            ChargingDepot depot,
            ChargerStall stall,
            Vin vin,
            BigDecimal requestedMaxKw,
            UUID relatedTripId,
            Instant pluggedInAt) {
        if (depot == null || stall == null) {
            throw new DomainRuleViolationException("Charging session requires both depot and stall");
        }
        if (vin == null) {
            throw new DomainRuleViolationException("Charging session VIN must not be null");
        }
        BigDecimal requested = requestedMaxKw != null ? requestedMaxKw : stall.getMaxKw();
        if (requested.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainRuleViolationException("Requested charging power kW must be strictly positive");
        }
        this.depot = depot;
        this.stall = stall;
        this.vin = vin;
        this.relatedTripId = relatedTripId;
        this.state = ChargingSessionState.PLUGGED_IN;
        this.requestedMaxKw = requested.min(stall.getMaxKw()).setScale(2, RoundingMode.HALF_UP);
        this.allocatedKw = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        this.energyDeliveredKwh = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        this.totalIdleMinutes = 0L;
        this.billableIdleMinutes = 0L;
        this.pluggedInAt = pluggedInAt != null ? pluggedInAt : Instant.now();
    }

    public void beginCharging(Instant startedAt) {
        this.state.assertTransitionAllowed(ChargingSessionState.CHARGING);
        this.state = ChargingSessionState.CHARGING;
        this.chargingStartedAt = startedAt != null ? startedAt : Instant.now();
    }

    public void updateAllocatedKw(BigDecimal newAllocatedKw) {
        if (newAllocatedKw == null || newAllocatedKw.compareTo(BigDecimal.ZERO) < 0) {
            throw new DomainRuleViolationException("Allocated kW must not be negative");
        }
        if (newAllocatedKw.compareTo(this.requestedMaxKw) > 0) {
            throw new DomainRuleViolationException(
                "Allocated kW (%s) cannot exceed effective stall/vehicle ceiling (%s)"
                    .formatted(newAllocatedKw, this.requestedMaxKw));
        }
        this.allocatedKw = newAllocatedKw.setScale(2, RoundingMode.DOWN);
    }

    public void completeSession(
            BigDecimal deliveredKwh,
            Instant chargingFinishedAt,
            Instant unpluggedAt,
            long graceMinutes) {
        this.state.assertTransitionAllowed(ChargingSessionState.COMPLETED);
        if (deliveredKwh == null || deliveredKwh.compareTo(BigDecimal.ZERO) < 0) {
            throw new DomainRuleViolationException("Delivered energy kWh must not be negative");
        }
        Instant end = unpluggedAt != null ? unpluggedAt : Instant.now();
        if (end.isBefore(this.pluggedInAt)) {
            throw new DomainRuleViolationException("Unplug timestamp cannot precede plug-in timestamp");
        }
        long idleMins = 0L;
        if (chargingFinishedAt != null) {
            if (chargingFinishedAt.isBefore(this.pluggedInAt) || chargingFinishedAt.isAfter(end)) {
                throw new DomainRuleViolationException(
                    "Charge-complete timestamp must fall between plug-in and unplug timestamps");
            }
            idleMins = Math.max(0L, Duration.between(chargingFinishedAt, end).toMinutes());
        }
        this.state = ChargingSessionState.COMPLETED;
        this.allocatedKw = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        this.energyDeliveredKwh = deliveredKwh.setScale(2, RoundingMode.HALF_UP);
        this.totalIdleMinutes = idleMins;
        this.billableIdleMinutes = Math.max(0L, idleMins - Math.max(0L, graceMinutes));
        this.completedAt = end;
    }

    public UUID getId() {
        return id;
    }

    public ChargingDepot getDepot() {
        return depot;
    }

    public ChargerStall getStall() {
        return stall;
    }

    public Vin getVin() {
        return vin;
    }

    public UUID getRelatedTripId() {
        return relatedTripId;
    }

    public ChargingSessionState getState() {
        return state;
    }

    public BigDecimal getRequestedMaxKw() {
        return requestedMaxKw;
    }

    public BigDecimal getAllocatedKw() {
        return allocatedKw;
    }

    public BigDecimal getEnergyDeliveredKwh() {
        return energyDeliveredKwh;
    }

    public long getTotalIdleMinutes() {
        return totalIdleMinutes;
    }

    public long getBillableIdleMinutes() {
        return billableIdleMinutes;
    }

    public Instant getPluggedInAt() {
        return pluggedInAt;
    }

    public Instant getChargingStartedAt() {
        return chargingStartedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }
}
