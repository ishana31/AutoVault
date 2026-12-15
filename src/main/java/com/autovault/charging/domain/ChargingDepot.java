package com.autovault.charging.domain;

import com.autovault.shared.exception.DomainRuleViolationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

@Entity
@Table(
    name = "charging_depots",
    indexes = {
        @Index(name = "idx_charging_depots_code", columnList = "depot_code", unique = true)
    }
)
public class ChargingDepot {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "depot_code", nullable = false, unique = true, length = 48)
    private String depotCode;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "transformer_capacity_kw", nullable = false, precision = 10, scale = 2)
    private BigDecimal transformerCapacityKw;

    protected ChargingDepot() {
    }

    public ChargingDepot(String depotCode, String name, BigDecimal transformerCapacityKw) {
        if (depotCode == null || depotCode.isBlank()) {
            throw new DomainRuleViolationException("Depot code must not be blank");
        }
        if (name == null || name.isBlank()) {
            throw new DomainRuleViolationException("Depot name must not be blank");
        }
        if (transformerCapacityKw == null || transformerCapacityKw.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainRuleViolationException("Depot transformer capacity kW must be strictly positive");
        }
        this.depotCode = depotCode.trim().toUpperCase();
        this.name = name.trim();
        this.transformerCapacityKw = transformerCapacityKw.setScale(2, RoundingMode.HALF_UP);
    }

    public UUID getId() {
        return id;
    }

    public String getDepotCode() {
        return depotCode;
    }

    public String getName() {
        return name;
    }

    public BigDecimal getTransformerCapacityKw() {
        return transformerCapacityKw;
    }
}
