package com.autovault.telemetry.domain;

import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Entity
@Table(
    name = "vehicle_telemetry_snapshots",
    indexes = {
        @Index(name = "idx_telemetry_snapshots_vin", columnList = "vin", unique = true)
    }
)
public class VehicleTelemetrySnapshot {

    private static final Set<String> CRITICAL_FAULT_PREFIXES =
        Set.of("BMS_", "HV_", "INV_", "BRAKE_", "THERMAL_");

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "vin", nullable = false, unique = true, updatable = false, length = 17)
    private Vin vin;

    @Column(name = "odometer_km", nullable = false, precision = 12, scale = 2)
    private BigDecimal odometerKm;

    @Column(name = "soc_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal stateOfChargePercent;

    @Column(name = "battery_temp_celsius", nullable = false, precision = 5, scale = 2)
    private BigDecimal batteryTempCelsius;

    @Column(name = "fault_codes_csv", length = 512)
    private String faultCodesCsv;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Version
    private long version;

    protected VehicleTelemetrySnapshot() {
    }

    public VehicleTelemetrySnapshot(
            Vin vin,
            BigDecimal odometerKm,
            BigDecimal stateOfChargePercent,
            BigDecimal batteryTempCelsius,
            Set<String> faultCodes,
            Instant recordedAt) {
        if (vin == null) {
            throw new DomainRuleViolationException("Telemetry VIN must not be null");
        }
        this.vin = vin;
        this.odometerKm = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        applyReading(odometerKm, stateOfChargePercent, batteryTempCelsius, faultCodes, recordedAt);
    }

    public void applyReading(
            BigDecimal newOdometerKm,
            BigDecimal newSocPercent,
            BigDecimal newBatteryTempCelsius,
            Set<String> faultCodes,
            Instant timestamp) {
        validateTelemetryBounds(newOdometerKm, newSocPercent, newBatteryTempCelsius);
        BigDecimal scaledOdometer = newOdometerKm.setScale(2, RoundingMode.HALF_UP);
        if (scaledOdometer.compareTo(this.odometerKm) < 0) {
            throw new DomainRuleViolationException(
                "Telemetry odometer regression for VIN %s: %s km < previous %s km"
                    .formatted(this.vin, scaledOdometer, this.odometerKm));
        }
        this.odometerKm = scaledOdometer;
        this.stateOfChargePercent = newSocPercent.setScale(2, RoundingMode.HALF_UP);
        this.batteryTempCelsius = newBatteryTempCelsius.setScale(2, RoundingMode.HALF_UP);
        this.faultCodesCsv = serializeFaultCodes(faultCodes);
        this.recordedAt = timestamp != null ? timestamp : Instant.now();
    }

    public void updateStateOfCharge(BigDecimal updatedSocPercent, Instant timestamp) {
        if (updatedSocPercent == null
                || updatedSocPercent.compareTo(BigDecimal.ZERO) < 0
                || updatedSocPercent.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new DomainRuleViolationException("State of charge must be between 0 and 100%");
        }
        this.stateOfChargePercent = updatedSocPercent.setScale(2, RoundingMode.HALF_UP);
        this.recordedAt = timestamp != null ? timestamp : Instant.now();
    }

    public static Set<String> extractCriticalFaultCodes(Set<String> rawCodes) {
        if (rawCodes == null || rawCodes.isEmpty()) {
            return Set.of();
        }
        return rawCodes.stream()
            .filter(code -> code != null && !code.isBlank())
            .map(code -> code.trim().toUpperCase(Locale.ROOT))
            .filter(code -> CRITICAL_FAULT_PREFIXES.stream().anyMatch(code::startsWith))
            .collect(Collectors.toUnmodifiableSet());
    }

    public Set<String> getDiagnosticFaultCodes() {
        if (faultCodesCsv == null || faultCodesCsv.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(faultCodesCsv.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static void validateTelemetryBounds(
            BigDecimal odometerKm, BigDecimal socPercent, BigDecimal tempCelsius) {
        if (odometerKm == null || odometerKm.compareTo(BigDecimal.ZERO) < 0) {
            throw new DomainRuleViolationException("Telemetry odometer km must not be negative");
        }
        if (socPercent == null
                || socPercent.compareTo(BigDecimal.ZERO) < 0
                || socPercent.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new DomainRuleViolationException("State-of-Charge (SoC %) must be within [0, 100]");
        }
        if (tempCelsius == null
                || tempCelsius.compareTo(BigDecimal.valueOf(-50)) < 0
                || tempCelsius.compareTo(BigDecimal.valueOf(130)) > 0) {
            throw new DomainRuleViolationException("Battery temperature Celsius out of plausible sensor bounds [-50, 130]");
        }
    }

    private static String serializeFaultCodes(Set<String> codes) {
        if (codes == null || codes.isEmpty()) {
            return "";
        }
        return codes.stream()
            .filter(c -> c != null && !c.isBlank())
            .map(c -> c.trim().toUpperCase(Locale.ROOT))
            .sorted()
            .collect(Collectors.joining(","));
    }

    public UUID getId() {
        return id;
    }

    public Vin getVin() {
        return vin;
    }

    public BigDecimal getOdometerKm() {
        return odometerKm;
    }

    public BigDecimal getStateOfChargePercent() {
        return stateOfChargePercent;
    }

    public BigDecimal getBatteryTempCelsius() {
        return batteryTempCelsius;
    }

    public Instant getRecordedAt() {
        return recordedAt;
    }
}
