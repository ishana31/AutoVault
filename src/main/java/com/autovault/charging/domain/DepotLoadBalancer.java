package com.autovault.charging.domain;

import com.autovault.shared.exception.DomainRuleViolationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pure domain calculator for proportional depot-level kW curtailment so aggregate stall draw
 * never exceeds the site transformer rating.
 */
public final class DepotLoadBalancer {

    private DepotLoadBalancer() {
    }

    public record SessionDemand(UUID sessionId, BigDecimal effectiveCeilingKw) {
        public SessionDemand {
            if (sessionId == null) {
                throw new DomainRuleViolationException("Session ID is required for load allocation");
            }
            if (effectiveCeilingKw == null || effectiveCeilingKw.compareTo(BigDecimal.ZERO) <= 0) {
                throw new DomainRuleViolationException("Effective ceiling kW must be positive");
            }
        }
    }

    public static Map<UUID, BigDecimal> allocateLoad(
            BigDecimal transformerCapacityKw, List<SessionDemand> activeDemands) {
        if (transformerCapacityKw == null || transformerCapacityKw.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainRuleViolationException("Transformer capacity kW must be strictly positive");
        }
        if (activeDemands == null || activeDemands.isEmpty()) {
            return Map.of();
        }

        BigDecimal totalRequestedKw = activeDemands.stream()
            .map(SessionDemand::effectiveCeilingKw)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        Map<UUID, BigDecimal> allocations = new LinkedHashMap<>();
        if (totalRequestedKw.compareTo(transformerCapacityKw) <= 0) {
            for (SessionDemand demand : activeDemands) {
                allocations.put(
                    demand.sessionId(),
                    demand.effectiveCeilingKw().setScale(2, RoundingMode.DOWN));
            }
            return Map.copyOf(allocations);
        }

        for (SessionDemand demand : activeDemands) {
            BigDecimal share = transformerCapacityKw
                .multiply(demand.effectiveCeilingKw())
                .divide(totalRequestedKw, 6, RoundingMode.DOWN)
                .setScale(2, RoundingMode.DOWN);
            allocations.put(demand.sessionId(), share.min(demand.effectiveCeilingKw()));
        }
        return Map.copyOf(allocations);
    }
}
