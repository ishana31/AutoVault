package com.autovault.maintenance.domain;

import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "safety_recalls",
    indexes = {
        @Index(name = "idx_safety_recalls_code", columnList = "recall_code", unique = true),
        @Index(name = "idx_safety_recalls_active", columnList = "active")
    }
)
public class SafetyRecall {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "recall_code", nullable = false, unique = true, length = 64)
    private String recallCode;

    @Column(name = "target_model", length = 120)
    private String targetModel;

    @Column(name = "target_vin", length = 17)
    private Vin targetVin;

    @Column(name = "description", nullable = false, length = 400)
    private String description;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    protected SafetyRecall() {
    }

    public SafetyRecall(
            String recallCode,
            String targetModel,
            Vin targetVin,
            String description,
            Instant issuedAt) {
        if (recallCode == null || recallCode.isBlank()) {
            throw new DomainRuleViolationException("Safety recall code must not be blank");
        }
        boolean hasModel = targetModel != null && !targetModel.isBlank();
        if (!hasModel && targetVin == null) {
            throw new DomainRuleViolationException("Safety recall must target either a vehicle model or a specific VIN");
        }
        if (description == null || description.isBlank()) {
            throw new DomainRuleViolationException("Safety recall description must not be blank");
        }
        this.recallCode = recallCode.trim().toUpperCase();
        this.targetModel = hasModel ? targetModel.trim() : null;
        this.targetVin = targetVin;
        this.description = description.trim();
        this.active = true;
        this.issuedAt = issuedAt != null ? issuedAt : Instant.now();
    }

    public boolean appliesTo(Vin vin, String vehicleModel) {
        if (!active) {
            return false;
        }
        if (targetVin != null && targetVin.equals(vin)) {
            return true;
        }
        return targetModel != null && vehicleModel != null
            && targetModel.equalsIgnoreCase(vehicleModel.trim());
    }

    public void markResolved(Instant timestamp) {
        this.active = false;
        this.resolvedAt = timestamp != null ? timestamp : Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getRecallCode() {
        return recallCode;
    }

    public String getTargetModel() {
        return targetModel;
    }

    public Vin getTargetVin() {
        return targetVin;
    }

    public String getDescription() {
        return description;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getIssuedAt() {
        return issuedAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }
}
