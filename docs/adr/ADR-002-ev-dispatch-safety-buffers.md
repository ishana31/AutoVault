# ADR-002: Dual-Guard EV Dispatch Range & Reserve Floor Policy

- **Status:** Accepted
- **Date:** 2026-06-10
- **Deciders:** Fleet Operations & Powertrain Engineering

## Context
Commercial EV range in real-world urban delivery deviates from nominal EPA/WLTP efficiency (`efficiencyKmPerKwh`) due to payload mass, HVAC draw, ambient temperature, and traffic grade. Dispatching a vehicle whose nominal range barely equals `plannedDistanceKm` risks stranding freight mid-route or deep-discharging lithium-ion packs below `10%` State-of-Charge (`SoC`), accelerating cell degradation.

## Decision
`RangeValidationPolicy` in `com.autovault.dispatch.domain` enforces **two independent pre-dispatch guards** both at reservation confirmation (`reserveTrip`) and immediately prior to road release (`dispatchTrip`):

1. **Minimum Dispatch Floor (`autovault.dispatch.minimum-reserve-soc-percent`, default `15.0%`):**
   Vehicles with `currentSocPercent < 15.0%` are barred from dispatch regardless of how short the planned route is.
2. **Proportional Route Safety Buffer (`autovault.dispatch.range-safety-buffer-ratio`, default `0.20`):**
   $$\text{estimatedRangeKm}(\text{SoC}) \ge \text{plannedDistanceKm} \times (1 + 0.20)$$
   where $\text{estimatedRangeKm}(\text{SoC}) = \text{batteryCapacityKwh} \times \frac{\text{SoC}}{100} \times \text{efficiencyKmPerKwh}$.

Additionally, if no `VehicleTelemetrySnapshot` has been ingested for a VIN, `DispatchService` fails closed (`DomainRuleViolationException`, `HTTP 422`) rather than assuming a full battery.

## Consequences
- **Positive:** Eliminates low-SoC stranding incidents and protects battery pack longevity; deterministic `BigDecimal` math avoids floating-point boundary drift.
- **Negative / Trade-offs:** Reduces maximum single-leg dispatchable distance to `83.3%` of current estimated range under default settings; cold-weather ambient derating (`batteryTempCelsius < 5 °C`) is a candidate future enhancement (tracked in backlog).
