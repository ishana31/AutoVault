package com.autovault.telemetry.event;

import com.autovault.shared.domain.Vin;
import com.autovault.shared.event.DomainEvent;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TelemetryHeartbeatIngestedEvent(
    UUID eventId,
    Vin vin,
    BigDecimal odometerKm,
    BigDecimal stateOfChargePercent,
    Instant occurredAt
) implements DomainEvent {
}
