# Specification: Dispatch Orchestration & EV Range Validation

## 1. Scope & Ownership
- **Modules:** `com.autovault.dispatch`, `com.autovault.analytics`
- **Primary Aggregates & Policies:** `TripReservation`, `TripStatus`, `VehicleSwapRecord`, `SwapIncidentReason`, `RangeValidationPolicy`, `DispatchService`, `EmergencySwapService`, `FleetAnalyticsService`
- **Cross-Module Collaborators:** Orchestrates `contracts`, `inventory`, `telemetry`, `maintenance`, and `charging` (read-only analytics).

## 2. Reservation & Trip Lifecycle (`TripStatus`)
`REQUESTED -> RESERVED -> DISPATCHED -> COMPLETED / CANCELLED`:
- `CANCELLED` is permitted from `REQUESTED` or `RESERVED`, never from `DISPATCHED` or `COMPLETED`.
- Confirming a reservation transitions an `AVAILABLE` vehicle to `RESERVED`.
- Dispatching a reservation transitions the vehicle to `IN_TRANSIT` and snapshots `startOdometerKm` (and `currentLegStartOdometerKm`).
- Completing a trip computes `actualDrivenKm = accumulatedPriorLegKm + (endOdometerKm - currentLegStartOdometerKm)` (reducing to `endOdometerKm - startOdometerKm` when no swaps occurred), `lateReturnMinutes = max(0, minutesBetween(plannedEnd, actualReturnAt))`, synchronizes `inventory` odometer, evaluates preventive maintenance mileage, and transitions the active vehicle to `CHARGING` (`returnToCharger = true`) or `AVAILABLE` / `RESERVED`.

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

## 5. Mid-Trip Emergency Vehicle Swap Engine (`EmergencySwapService`)
Active `DISPATCHED` trips encountering roadside breakdowns can atomically swap to an eligible replacement vehicle while preserving multi-leg mileage and billing invariants.

### 5.1 Incident Classification (`SwapIncidentReason`)
- `MECHANICAL_FAULT` — fleet-fault mechanical failure (qualifies for SLA disruption credit).
- `BATTERY_DEPLETION` — fleet-fault unexpected battery depletion (qualifies for SLA disruption credit).
- `THERMAL_ALERT` — fleet-fault battery/drivetrain thermal alert (qualifies for SLA disruption credit).
- `DRIVER_DAMAGE` — driver-caused damage (supports optional customer damage charge on the generated `POST_TRIP_DAMAGE` work order; excluded from SLA disruption credit).

### 5.2 Max-2-Swap Invariant & Preconditions
- Only `DISPATCHED` reservations may execute a swap or query swap candidates.
- Each reservation supports a strict maximum of **2 emergency swaps** (`TripReservation.MAX_SWAPS_PER_RESERVATION = 2`). A 3rd attempt throws `DomainRuleViolationException` (`HTTP 422 Unprocessable Entity`).
- `outgoingIncidentOdometerKm` must be greater than or equal to both the current leg's starting odometer and the outgoing vehicle's recorded odometer.

### 5.3 Candidate Eligibility & SLA Auto-Upgrade Hierarchy
Every candidate replacement vehicle must satisfy:
1. Different VIN from the active outgoing vehicle and currently in `AVAILABLE` lifecycle state.
2. **SLA Class Hierarchy** (relative to `TripReservation.originalVehicleClass`, never downgrading):
   - `STANDARD`: strictly limited to vehicle classes explicitly permitted in `FleetContract.allowedVehicleClasses` with rank `>= bookedClass`.
   - `PRIORITY` & `DEDICATED`: permit exact booked class, contract-permitted classes, and **upward auto-upgrade** to any higher class tier (`classTierRank(candidate) > classTierRank(booked)`), with no class surcharge on the trip invoice.
3. Zero overlapping `RESERVED`/`DISPATCHED` reservations during the remaining trip window.
4. Passes `MaintenanceService.assertDispatchEligible(candidate, remainingPlannedDistanceKm)`.
5. Latest telemetry snapshot exists and passes `RangeValidationPolicy` for `remainingPlannedDistanceKm`.

### 5.4 Deterministic 4-Key Candidate Comparator
Eligible candidates are ranked deterministically via `EmergencySwapService.CANDIDATE_COMPARATOR`:
1. `classTierDelta` ascending (exact booked class first, then minimal upward SLA upgrade)
2. `stateOfChargePercent` descending (highest battery readiness first)
3. `currentOdometerKm` ascending (lowest vehicle wear first)
4. `vin` lexicographical ascending (deterministic tie-breaker)

### 5.5 Atomic Swap Execution (`swapActiveVehicle`)
Within a single `@Transactional` boundary:
1. Synchronizes outgoing vehicle odometer to `outgoingIncidentOdometerKm` and transitions outgoing vehicle to `MAINTENANCE_HOLD`.
2. Opens a maintenance `WorkOrder` linked to `reservationId` (`POST_TRIP_DAMAGE` for `DRIVER_DAMAGE`; fault/corrective work order for fleet faults).
3. Transitions incoming replacement vehicle (`AVAILABLE -> RESERVED -> IN_TRANSIT`).
4. Updates `TripReservation`: records prior-leg mileage (`accumulatedPriorLegKm += legDrivenKm`), swaps active `vin`, resets `currentLegStartOdometerKm` to incoming vehicle's odometer, and increments `swapCount`.
5. Persists an immutable `VehicleSwapRecord` audit row (`swapSequence` 1 or 2).

When `DispatchService.completeTrip` later closes the final leg, `actualDrivenKm = accumulatedPriorLegKm + (endingOdometerKm - currentLegStartOdometerKm)` captures total distance across all vehicle legs.

## 6. Swap & Fleet Readiness REST Endpoints
- `POST /api/v1/dispatch/reservations/{reservationId}/swap-vehicle` (`201 Created` / `422 Unprocessable Entity` / `404 Not Found`)
- `GET /api/v1/dispatch/reservations/{reservationId}/swaps` (`200 OK` ordered by `swapSequence ASC`)
- `GET /api/v1/dispatch/reservations/{reservationId}/swap-candidates?currentOdometerKm=...` (`200 OK` ranked by 4-key comparator)
- `GET /api/v1/fleet/analytics/readiness` (`200 OK` real-time `FleetReadinessSnapshot` with lifecycle counts, dispatch readiness %, average SoC, recalls, holds, active trips, swap count, and per-class breakdown)
