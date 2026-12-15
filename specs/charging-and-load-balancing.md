# Specification: Depot Charging & Dynamic Transformer Load Balancing

## 1. Scope & Ownership
- **Module:** `com.autovault.charging`
- **Primary Aggregates & Calculators:** `ChargingDepot`, `ChargerStall`, `ChargingSession`, `DepotLoadBalancer`, `ChargingSessionService`
- **Cross-Module Collaborators:** Transitions `AVAILABLE <-> CHARGING` in `com.autovault.inventory`; supplies `energyDeliveredKwh` and `billableIdleMinutes` to `com.autovault.billing`.

## 2. Depot & Stall Hardware Invariants
1. **Depot Transformer Rating (`ChargingDepot`):** `transformerCapacityKw > 0` (unique uppercase `depotCode`).
2. **Stall Rating (`ChargerStall`):** `0 < maxKw <= depot.transformerCapacityKw` (unique `stallNumber` per depot).
3. **Stall Exclusivity:** A stall cannot accept a new `PLUGGED_IN` session while another session on that stall is in `PLUGGED_IN` or `CHARGING` (`HTTP 409 Conflict`).

## 3. Session Lifecycle (`ChargingSessionState`)
`PLUGGED_IN -> CHARGING -> COMPLETED` (early unplug `PLUGGED_IN -> COMPLETED` with `0 kWh` is also permitted).
- `effectiveCeilingKw = min(stall.maxKw, requestedMaxKw)`.
- If the vehicle in `inventory` is `AVAILABLE` on plug-in, it transitions to `CHARGING` and returns to `AVAILABLE` upon `COMPLETED`. Vehicles charging mid-trip (`IN_TRANSIT` with `relatedTripId`) remain `IN_TRANSIT`.

## 4. Dynamic Site-Level kW Allocation (`DepotLoadBalancer`)
Whenever any session at a depot enters `CHARGING` or `COMPLETED`, `ChargingSessionService` rebalances all currently `CHARGING` sessions $i \in \{1..N\}$ at that depot:

- Let $D = \sum_{i=1}^N \text{effectiveCeilingKw}_i$ and $C = \text{transformerCapacityKw}$.
- **Unconstrained ($D \le C$):** $\text{allocatedKw}_i = \text{effectiveCeilingKw}_i$.
- **Constrained ($D > C$):** Proportional curtailment with floor rounding (`RoundingMode.DOWN` to 2 decimals):
  $$\text{allocatedKw}_i = \left\lfloor C \times \frac{\text{effectiveCeilingKw}_i}{D} \right\rfloor_{2}$$
- **Strict Transformer Invariant:** $\sum_{i=1}^N \text{allocatedKw}_i \le C$ holds under all demand combinations, including repeating decimals (e.g., three `150 kW` stalls sharing a `200 kW` transformer each receive `66.66 kW`, summing to `199.98 kW <= 200.00 kW`).

## 5. Post-Charge Idle Grace Period & Billable Idle Minutes
When completing a session with `(chargingFinishedAt, unpluggedAt)`:
- `totalIdleMinutes = max(0, minutesBetween(chargingFinishedAt, unpluggedAt))`.
- `billableIdleMinutes = max(0, totalIdleMinutes - idleGraceMinutes)`, where `autovault.charging.idle-grace-minutes` defaults to `15` minutes and `autovault.charging.idle-fee-per-minute-usd` defaults to `$0.40/min`.
