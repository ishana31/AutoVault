package com.autovault.telemetry.event;

import com.autovault.shared.domain.Vin;
import com.autovault.shared.event.DomainEvent;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record BatteryThermalAlertEvent(
    UUID eventId,
    Vin vin,
    BigDecimal batteryTempCelsius,
    BigDecimal thresholdCelsius,
    Instant occurredAt
) implements DomainEvent {
}
