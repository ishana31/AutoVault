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

    private static final BigDecimal COLD_WEATHER_THRESHOLD_CELSIUS = new BigDecimal("5.0");
    private static final BigDecimal COLD_WEATHER_DERATING_MULTIPLIER = new BigDecimal("0.80");

    private RangeValidationPolicy() {
    }

    public static void assertRangeSufficient(
            Vehicle vehicle,
            BigDecimal currentSocPercent,
            BigDecimal plannedDistanceKm,
            BigDecimal safetyBufferRatio,
            BigDecimal minimumReserveSocPercent) {
        assertRangeSufficient(
            vehicle,
            currentSocPercent,
            plannedDistanceKm,
            safetyBufferRatio,
            minimumReserveSocPercent,
            null);
    }

    public static void assertRangeSufficient(
            Vehicle vehicle,
            BigDecimal currentSocPercent,
            BigDecimal plannedDistanceKm,
            BigDecimal safetyBufferRatio,
            BigDecimal minimumReserveSocPercent,
            BigDecimal batteryTempCelsius) {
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
        BigDecimal standardRangeKm = vehicle.estimateRangeKm(currentSocPercent);
        boolean coldWeatherDerated = batteryTempCelsius != null
            && batteryTempCelsius.compareTo(COLD_WEATHER_THRESHOLD_CELSIUS) < 0;
        BigDecimal effectiveRangeKm = coldWeatherDerated
            ? standardRangeKm.multiply(COLD_WEATHER_DERATING_MULTIPLIER).setScale(2, RoundingMode.HALF_UP)
            : standardRangeKm;

        if (effectiveRangeKm.compareTo(requiredRangeKm) < 0) {
            String bufferPercent = safetyBufferRatio
                .multiply(BigDecimal.valueOf(100))
                .stripTrailingZeros()
                .toPlainString();
            if (coldWeatherDerated) {
                throw new DomainRuleViolationException(
                    "Insufficient battery range due to cold-weather derating (20%% at %s°C) for VIN %s: effective %s km (standard %s km) at %s%% SoC, required %s km (%s km + %s%% safety buffer)"
                        .formatted(
                            batteryTempCelsius,
                            vehicle.getVin(),
                            effectiveRangeKm,
                            standardRangeKm,
                            currentSocPercent,
                            requiredRangeKm,
                            plannedDistanceKm,
                            bufferPercent));
            }
            throw new DomainRuleViolationException(
                "Insufficient battery range for VIN %s: estimated %s km at %s%% SoC, required %s km (%s km + %s%% safety buffer)"
                    .formatted(
                        vehicle.getVin(),
                        effectiveRangeKm,
                        currentSocPercent,
                        requiredRangeKm,
                        plannedDistanceKm,
                        bufferPercent));
        }
    }
}
