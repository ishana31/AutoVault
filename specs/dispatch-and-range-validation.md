# Specification: Dispatch Orchestration & EV Range Validation

## 1. Scope & Ownership
- **Module:** `com.autovault.dispatch`
- **Primary Aggregates & Policies:** `TripReservation`, `TripStatus`, `VehicleSwapRecord`, `RangeValidationPolicy`, `DispatchService`
- **Cross-Module Collaborators:** Orchestrates `contracts`, `inventory`, `telemetry`, and `maintenance`.

## 2. Reservation & Trip Lifecycle (`TripStatus`)
`REQUESTED -> RESERVED -> DISPATCHED -> COMPLETED / CANCELLED`:
- `CANCELLED` is permitted from `REQUESTED` or `RESERVED`, never from `DISPATCHED` or `COMPLETED`.
- Confirming a reservation transitions an `AVAILABLE` vehicle to `RESERVED`.
- Dispatching a reservation transitions the vehicle to `IN_TRANSIT` and snapshots `startOdometerKm`.
- Completing a trip computes `actualDrivenKm = endOdometerKm - startOdometerKm`, `lateReturnMinutes = max(0, minutesBetween(plannedEnd, actualReturnAt))`, synchronizes `inventory` odometer, evaluates preventive maintenance mileage, and transitions the vehicle to `CHARGING` (`returnToCharger = true`) or `AVAILABLE` / `RESERVED`.

## 3. Five-Gate Pre-Reservation Validation (`DispatchService.reserveTrip`)
Before confirming any reservation, `DispatchService` enforces all five cross-module invariants:
1. **Contract Eligibility (`contracts`):** Contract exists, is not `suspended`, covers the entire `[plannedStart, plannedEnd)` window, and permits the vehicle's `VehicleClass`.
2. **Maintenance Readiness (`maintenance`):** Vehicle is not in `MAINTENANCE_HOLD`, has no active `SafetyRecall`, has no `OPEN`/`IN_PROGRESS` work orders, and `currentOdometerKm + plannedDistanceKm < nextPreventiveServiceDueKm(vin)`.
3. **Schedule Exclusivity (`shared.TimeWindow`):** Zero `RESERVED` or `DISPATCHED` reservations for the same `Vin` overlap `[plannedStart, plannedEnd)` (`HTTP 409 Conflict`). Adjacent windows (`endA == startB`) are permitted.
4. **Inventory Lifecycle (`inventory`):** Vehicle must be in `AVAILABLE` (or `RESERVED` for a non-overlapping slot).
5. **Battery Range & Safety Buffer (`telemetry` + `RangeValidationPolicy`):**
   - Latest telemetry snapshot must exist.
   - `currentSocPercent >= autovault.dispatch.minimum-reserve-soc-percent` (default `15.0%`).
   - Estimated range at current SoC must cover planned distance plus safety buffer (`autovault.dispatch.range-safety-buffer-ratio`, default `0.20` / `+20%`):
     $$\text{estimatedRangeKm}(\text{SoC}) \ge \text{plannedDistanceKm} \times (1 + \text{safetyBufferRatio})$$

## 4. Pre-Release Re-Verification (`DispatchService.dispatchTrip`)
Because telemetry fault codes, thermal spikes, or safety recalls may arrive *between* reservation creation and road departure, `dispatchTrip` re-runs both `MaintenanceService.assertDispatchEligible` and `RangeValidationPolicy.assertRangeSufficient` before transitioning the vehicle to `IN_TRANSIT`.

## 5. Mid-Trip Emergency Vehicle Swap (`VehicleSwapRecord`)
While a `TripReservation` is in `DISPATCHED` state, dispatch supports atomic mid-trip emergency vehicle replacement:
- **Incident Reasons:** Typed swap reasons cover `MECHANICAL_FAULT`, `BATTERY_DEPLETION`, `THERMAL_ALERT`, and `DRIVER_DAMAGE`.
- **Swap History & Hard Cap:** Swaps are persisted as an ordered `VehicleSwapRecord` history per reservation with a hard maximum of `2` swaps; attempting a 3rd swap raises `DomainRuleViolationException` (`HTTP 422 Unprocessable Entity`).
- **Replacement Selection:** Supports both an explicit replacement VIN and automatic optimal vehicle selection using candidate eligibility gates and ranking rules (including SLA auto-upgrade ranking).
- **Atomic Cross-Module Execution & Error Handling:**
  - Allowed only when `TripReservation` is `DISPATCHED` (non-`DISPATCHED` state raises `InvalidStateTransitionException`, `HTTP 409 Conflict`).
  - Fails atomically with `HTTP 422` (`DomainRuleViolationException`) or `HTTP 409` (`InvalidStateTransitionException`) via RFC 7807 `ProblemDetail` when zero eligible replacement vehicles exist or an explicit VIN fails readiness/eligibility gates.
  - Updates vehicle odometers, inventory lifecycle states, maintenance work orders, and charging sessions within a single atomic operation.
- **REST Endpoints:**
  - `POST /api/v1/dispatch/reservations/{id}/swap-vehicle` — Execute emergency vehicle swap.
  - `GET /api/v1/dispatch/reservations/{id}/swaps` — Retrieve ordered `VehicleSwapRecord` history.
  - `GET /api/v1/dispatch/reservations/{id}/swap-candidates` — Retrieve ranked eligible replacement candidates.
