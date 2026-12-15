package com.autovault.dispatch.domain;

import com.autovault.inventory.domain.Vehicle;
import com.autovault.shared.exception.DomainRuleViolationException;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Validates that a vehicle's current battery State-of-Charge satisfies both the minimum
 * reserve floor and the planned route distance plus a safety buffer ratio.
 */
public final class RangeValidationPolicy {

    private RangeValidationPolicy() {
    }

    public static void assertRangeSufficient(
            Vehicle vehicle,
            BigDecimal currentSocPercent,
            BigDecimal plannedDistanceKm,
            BigDecimal safetyBufferRatio,
            BigDecimal minimumReserveSocPercent) {
        if (plannedDistanceKm == null || plannedDistanceKm.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainRuleViolationException("Planned trip distance km must be strictly positive");
        }
        if (currentSocPercent.compareTo(minimumReserveSocPercent) < 0) {
            throw new DomainRuleViolationException(
                "Vehicle %s current SoC (%s%%) is below minimum dispatch floor (%s%%)"
                    .formatted(vehicle.getVin(), currentSocPercent, minimumReserveSocPercent));
        }

        BigDecimal multiplier = BigDecimal.ONE.add(safetyBufferRatio);
        BigDecimal requiredRangeKm = plannedDistanceKm
            .multiply(multiplier)
            .setScale(2, RoundingMode.HALF_UP);
        BigDecimal estimatedRangeKm = vehicle.estimateRangeKm(currentSocPercent);

        if (estimatedRangeKm.compareTo(requiredRangeKm) < 0) {
            throw new DomainRuleViolationException(
                "Insufficient battery range for VIN %s: estimated %s km at %s%% SoC, required %s km (%s km + %s%% safety buffer)"
                    .formatted(
                        vehicle.getVin(),
                        estimatedRangeKm,
                        currentSocPercent,
                        requiredRangeKm,
                        plannedDistanceKm,
                        safetyBufferRatio.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString()));
        }
    }
}
