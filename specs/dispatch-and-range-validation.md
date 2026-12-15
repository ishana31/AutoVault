# Specification: Dispatch Orchestration & EV Range Validation

## 1. Scope & Ownership
- **Module:** `com.autovault.dispatch`
- **Primary Aggregates & Policies:** `TripReservation`, `TripStatus`, `RangeValidationPolicy`, `DispatchService`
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
   - **Cold-Weather Range Derating (`batteryTempCelsius < 5.0°C`):** When the latest telemetry battery temperature is strictly below `5.0°C`, usable range is derated by `20%` (`effectiveRangeKm = estimatedRangeKm(SoC) * 0.80`, rounded `HALF_UP` to 2 decimal places). When `batteryTempCelsius >= 5.0°C` (or unreported), `effectiveRangeKm = estimatedRangeKm(SoC)` with zero derating.
   - Effective range must cover planned distance plus safety buffer (`autovault.dispatch.range-safety-buffer-ratio`, default `0.20` / `+20%`), otherwise `DomainRuleViolationException` is thrown (indicating cold-weather derating insufficiency when derated):
     $$\text{effectiveRangeKm}(\text{SoC}, T_{\text{batt}}) \ge \text{plannedDistanceKm} \times (1 + \text{safetyBufferRatio})$$

## 4. Pre-Release Re-Verification (`DispatchService.dispatchTrip`)
Because telemetry fault codes, thermal spikes, cold-weather temperature drops below `5.0°C`, or safety recalls may arrive *between* reservation creation and road departure, `dispatchTrip` re-runs both `MaintenanceService.assertDispatchEligible` and `RangeValidationPolicy.assertRangeSufficient` against the latest telemetry snapshot before transitioning the vehicle to `IN_TRANSIT`.
