package com.autovault.inventory.domain;

import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import com.autovault.shared.exception.InvalidStateTransitionException;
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
    name = "fleet_vehicles",
    indexes = {
        @Index(name = "idx_fleet_vehicles_vin", columnList = "vin", unique = true),
        @Index(name = "idx_fleet_vehicles_status", columnList = "status"),
        @Index(name = "idx_fleet_vehicles_model", columnList = "model")
    }
)
public class Vehicle {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "vin", nullable = false, unique = true, updatable = false, length = 17)
    private Vin vin;

    @Column(name = "model", nullable = false, length = 120)
    private String model;

    @Enumerated(EnumType.STRING)
    @Column(name = "vehicle_class", nullable = false, length = 32)
    private VehicleClass vehicleClass;

    @Column(name = "battery_capacity_kwh", nullable = false, precision = 8, scale = 2)
    private BigDecimal batteryCapacityKwh;

    @Column(name = "efficiency_km_per_kwh", nullable = false, precision = 6, scale = 2)
    private BigDecimal efficiencyKmPerKwh;

    @Column(name = "current_odometer_km", nullable = false, precision = 12, scale = 2)
    private BigDecimal currentOdometerKm;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private VehicleLifecycleState status;

    @Column(name = "hold_reason", length = 255)
    private String holdReason;

    @Column(name = "registered_at", nullable = false, updatable = false)
    private Instant registeredAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected Vehicle() {
    }

    public Vehicle(
            Vin vin,
            String model,
            VehicleClass vehicleClass,
            BigDecimal batteryCapacityKwh,
            BigDecimal efficiencyKmPerKwh,
            BigDecimal initialOdometerKm,
            Instant registeredAt) {
        if (vin == null) {
            throw new DomainRuleViolationException("Vehicle VIN must not be null");
        }
        if (model == null || model.isBlank()) {
            throw new DomainRuleViolationException("Vehicle model must not be blank");
        }
        if (vehicleClass == null) {
            throw new DomainRuleViolationException("Vehicle class must not be null");
        }
        if (batteryCapacityKwh == null || batteryCapacityKwh.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainRuleViolationException("Battery capacity kWh must be strictly positive");
        }
        if (efficiencyKmPerKwh == null || efficiencyKmPerKwh.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainRuleViolationException("Efficiency km/kWh must be strictly positive");
        }
        if (initialOdometerKm == null || initialOdometerKm.compareTo(BigDecimal.ZERO) < 0) {
            throw new DomainRuleViolationException("Initial odometer reading must not be negative");
        }
        Instant timestamp = registeredAt != null ? registeredAt : Instant.now();
        this.vin = vin;
        this.model = model.trim();
        this.vehicleClass = vehicleClass;
        this.batteryCapacityKwh = batteryCapacityKwh.setScale(2, RoundingMode.HALF_UP);
        this.efficiencyKmPerKwh = efficiencyKmPerKwh.setScale(2, RoundingMode.HALF_UP);
        this.currentOdometerKm = initialOdometerKm.setScale(2, RoundingMode.HALF_UP);
        this.status = VehicleLifecycleState.ONBOARDING;
        this.registeredAt = timestamp;
        this.updatedAt = timestamp;
    }

    public void transitionTo(VehicleLifecycleState targetState) {
        this.status.assertTransitionAllowed(targetState);
        if (targetState != VehicleLifecycleState.MAINTENANCE_HOLD) {
            this.holdReason = null;
        }
        this.status = targetState;
        this.updatedAt = Instant.now();
    }

    public void placeOnMaintenanceHold(String reason) {
        if (this.status == VehicleLifecycleState.DECOMMISSIONED) {
            throw new InvalidStateTransitionException(
                "Vehicle", this.status.name(), VehicleLifecycleState.MAINTENANCE_HOLD.name());
        }
        if (this.status != VehicleLifecycleState.MAINTENANCE_HOLD) {
            this.status.assertTransitionAllowed(VehicleLifecycleState.MAINTENANCE_HOLD);
            this.status = VehicleLifecycleState.MAINTENANCE_HOLD;
        }
        this.holdReason = (reason == null || reason.isBlank()) ? "Unspecified maintenance hold" : reason.trim();
        this.updatedAt = Instant.now();
    }

    public void releaseMaintenanceHold() {
        if (this.status != VehicleLifecycleState.MAINTENANCE_HOLD) {
            throw new InvalidStateTransitionException(
                "Cannot release maintenance hold when vehicle is in state " + this.status);
        }
        this.status = VehicleLifecycleState.AVAILABLE;
        this.holdReason = null;
        this.updatedAt = Instant.now();
    }

    public void recordOdometerReading(BigDecimal newOdometerKm) {
        if (newOdometerKm == null) {
            throw new DomainRuleViolationException("Odometer reading must not be null");
        }
        BigDecimal scaled = newOdometerKm.setScale(2, RoundingMode.HALF_UP);
        if (scaled.compareTo(this.currentOdometerKm) < 0) {
            throw new DomainRuleViolationException(
                "Non-monotonic odometer reading for VIN %s: %s km is less than current %s km"
                    .formatted(this.vin, scaled, this.currentOdometerKm));
        }
        this.currentOdometerKm = scaled;
        this.updatedAt = Instant.now();
    }

    public BigDecimal estimateRangeKm(BigDecimal stateOfChargePercent) {
        if (stateOfChargePercent == null
                || stateOfChargePercent.compareTo(BigDecimal.ZERO) < 0
                || stateOfChargePercent.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new DomainRuleViolationException("State of charge must be between 0 and 100%");
        }
        BigDecimal usableEnergyKwh = this.batteryCapacityKwh
            .multiply(stateOfChargePercent)
            .divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);
        return usableEnergyKwh.multiply(this.efficiencyKmPerKwh).setScale(2, RoundingMode.HALF_UP);
    }

    public BigDecimal fullChargeRangeKm() {
        return this.batteryCapacityKwh.multiply(this.efficiencyKmPerKwh).setScale(2, RoundingMode.HALF_UP);
    }

    public UUID getId() {
        return id;
    }

    public Vin getVin() {
        return vin;
    }

    public String getModel() {
        return model;
    }

    public VehicleClass getVehicleClass() {
        return vehicleClass;
    }

    public BigDecimal getBatteryCapacityKwh() {
        return batteryCapacityKwh;
    }

    public BigDecimal getEfficiencyKmPerKwh() {
        return efficiencyKmPerKwh;
    }

    public BigDecimal getCurrentOdometerKm() {
        return currentOdometerKm;
    }

    public VehicleLifecycleState getStatus() {
        return status;
    }

    public String getHoldReason() {
        return holdReason;
    }

    public Instant getRegisteredAt() {
        return registeredAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
