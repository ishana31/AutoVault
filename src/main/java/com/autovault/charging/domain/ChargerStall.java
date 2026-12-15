package com.autovault.charging.domain;

import com.autovault.shared.exception.DomainRuleViolationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

@Entity
@Table(
    name = "charger_stalls",
    indexes = {
        @Index(name = "idx_charger_stalls_depot_number", columnList = "depot_id,stall_number", unique = true)
    }
)
public class ChargerStall {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "depot_id", nullable = false)
    private ChargingDepot depot;

    @Column(name = "stall_number", nullable = false, length = 32)
    private String stallNumber;

    @Column(name = "max_kw", nullable = false, precision = 8, scale = 2)
    private BigDecimal maxKw;

    protected ChargerStall() {
    }

    public ChargerStall(ChargingDepot depot, String stallNumber, BigDecimal maxKw) {
        if (depot == null) {
            throw new DomainRuleViolationException("Charger stall must belong to a depot");
        }
        if (stallNumber == null || stallNumber.isBlank()) {
            throw new DomainRuleViolationException("Stall number must not be blank");
        }
        if (maxKw == null || maxKw.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainRuleViolationException("Stall max kW must be strictly positive");
        }
        if (maxKw.compareTo(depot.getTransformerCapacityKw()) > 0) {
            throw new DomainRuleViolationException(
                "Single stall rating (%s kW) cannot exceed depot transformer capacity (%s kW)"
                    .formatted(maxKw, depot.getTransformerCapacityKw()));
        }
        this.depot = depot;
        this.stallNumber = stallNumber.trim().toUpperCase();
        this.maxKw = maxKw.setScale(2, RoundingMode.HALF_UP);
    }

    public UUID getId() {
        return id;
    }

    public ChargingDepot getDepot() {
        return depot;
    }

    public String getStallNumber() {
        return stallNumber;
    }

    public BigDecimal getMaxKw() {
        return maxKw;
    }
}
