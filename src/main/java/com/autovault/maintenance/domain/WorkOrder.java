package com.autovault.maintenance.domain;

import com.autovault.shared.domain.Money;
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
    name = "maintenance_work_orders",
    indexes = {
        @Index(name = "idx_work_orders_vin_status", columnList = "vin,status"),
        @Index(name = "idx_work_orders_related_trip", columnList = "related_trip_id")
    }
)
public class WorkOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "vin", nullable = false, updatable = false, length = 17)
    private Vin vin;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 32)
    private WorkOrderType type;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private WorkOrderStatus status;

    @Column(name = "related_trip_id")
    private UUID relatedTripId;

    @Column(name = "odometer_at_creation_km", nullable = false, precision = 12, scale = 2)
    private BigDecimal odometerAtCreationKm;

    @Column(name = "completed_at_odometer_km", precision = 12, scale = 2)
    private BigDecimal completedAtOdometerKm;

    @Column(name = "customer_charge_usd", nullable = false, precision = 12, scale = 2)
    private BigDecimal customerChargeUsd;

    @Column(name = "summary", nullable = false, length = 255)
    private String summary;

    @Column(name = "resolution_notes", length = 500)
    private String resolutionNotes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Version
    private long version;

    protected WorkOrder() {
    }

    public WorkOrder(
            Vin vin,
            WorkOrderType type,
            BigDecimal odometerAtCreationKm,
            Money customerCharge,
            UUID relatedTripId,
            String summary,
            Instant createdAt) {
        if (vin == null) {
            throw new DomainRuleViolationException("WorkOrder VIN must not be null");
        }
        if (type == null) {
            throw new DomainRuleViolationException("WorkOrder type must not be null");
        }
        if (odometerAtCreationKm == null || odometerAtCreationKm.compareTo(BigDecimal.ZERO) < 0) {
            throw new DomainRuleViolationException("WorkOrder odometer reading must not be negative");
        }
        if (summary == null || summary.isBlank()) {
            throw new DomainRuleViolationException("WorkOrder summary must not be blank");
        }
        Money charge = customerCharge != null ? customerCharge : Money.zeroUsd();
        if (charge.isNegative()) {
            throw new DomainRuleViolationException("Customer damage/inspection charge must not be negative");
        }
        if (!Money.USD.equals(charge.currency())) {
            throw new DomainRuleViolationException("WorkOrder customer charge must be denominated in USD");
        }
        this.vin = vin;
        this.type = type;
        this.status = WorkOrderStatus.OPEN;
        this.odometerAtCreationKm = odometerAtCreationKm.setScale(2, RoundingMode.HALF_UP);
        this.customerChargeUsd = charge.amount();
        this.relatedTripId = relatedTripId;
        this.summary = summary.trim();
        this.createdAt = createdAt != null ? createdAt : Instant.now();
    }

    public void startWork() {
        this.status.assertTransitionAllowed(WorkOrderStatus.IN_PROGRESS);
        this.status = WorkOrderStatus.IN_PROGRESS;
    }

    public void completeWork(BigDecimal completionOdometerKm, String resolutionNotes, Instant completedAt) {
        this.status.assertTransitionAllowed(WorkOrderStatus.COMPLETED);
        BigDecimal effectiveOdometer = completionOdometerKm != null
            ? completionOdometerKm.setScale(2, RoundingMode.HALF_UP)
            : this.odometerAtCreationKm;
        if (effectiveOdometer.compareTo(this.odometerAtCreationKm) < 0) {
            throw new DomainRuleViolationException("WorkOrder completion odometer cannot be less than creation odometer");
        }
        this.status = WorkOrderStatus.COMPLETED;
        this.completedAtOdometerKm = effectiveOdometer;
        this.resolutionNotes = resolutionNotes != null ? resolutionNotes.trim() : "Completed";
        this.completedAt = completedAt != null ? completedAt : Instant.now();
    }

    public boolean isBlocking() {
        return this.status == WorkOrderStatus.OPEN || this.status == WorkOrderStatus.IN_PROGRESS;
    }

    public Money getCustomerCharge() {
        return Money.usd(customerChargeUsd);
    }

    public UUID getId() {
        return id;
    }

    public Vin getVin() {
        return vin;
    }

    public WorkOrderType getType() {
        return type;
    }

    public WorkOrderStatus getStatus() {
        return status;
    }

    public UUID getRelatedTripId() {
        return relatedTripId;
    }

    public BigDecimal getOdometerAtCreationKm() {
        return odometerAtCreationKm;
    }

    public BigDecimal getCompletedAtOdometerKm() {
        return completedAtOdometerKm;
    }

    public String getSummary() {
        return summary;
    }

    public String getResolutionNotes() {
        return resolutionNotes;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }
}
