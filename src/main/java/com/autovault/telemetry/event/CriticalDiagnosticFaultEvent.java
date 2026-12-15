package com.autovault.telemetry.event;

import com.autovault.shared.domain.Vin;
import com.autovault.shared.event.DomainEvent;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record CriticalDiagnosticFaultEvent(
    UUID eventId,
    Vin vin,
    Set<String> criticalFaultCodes,
    BigDecimal odometerKm,
    Instant occurredAt
) implements DomainEvent {

    public CriticalDiagnosticFaultEvent {
        criticalFaultCodes = Set.copyOf(criticalFaultCodes);
    }
}
