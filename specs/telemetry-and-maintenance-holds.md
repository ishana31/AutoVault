# Specification: Vehicle Telemetry Ingestion & Maintenance Holds

## 1. Scope & Ownership
- **Modules:** `com.autovault.telemetry`, `com.autovault.maintenance`
- **Cross-Module Collaborators:** Synchronizes odometer and `MAINTENANCE_HOLD` state with `com.autovault.inventory`; provides readiness gates to `com.autovault.dispatch` and trip inspection charges to `com.autovault.billing`.

## 2. Telemetry Heartbeat Invariants (`TelemetryIngestionService`)
Each telemetry heartbeat supplies `(vin, odometerKm, stateOfChargePercent, batteryTempCelsius, diagnosticFaultCodes, recordedAt)`:
1. **Vehicle Existence & Monotonic Odometer:** Calls `VehicleInventoryService.synchronizeOdometer(vin, odometerKm)`. Any reading strictly lower than the stored odometer throws `DomainRuleViolationException` (`HTTP 422`).
2. **Sensor Bounds:**
   - `stateOfChargePercent` $\in [0.00, 100.00]$.
   - `batteryTempCelsius` $\in [-50.00, 130.00]$.
3. **Domain Event Publication:**
   - `TelemetryHeartbeatIngestedEvent` — emitted on every valid heartbeat.
   - `CriticalDiagnosticFaultEvent` — emitted when any fault code begins with `BMS_`, `HV_`, `INV_`, `BRAKE_`, or `THERMAL_`.
   - `BatteryThermalAlertEvent` — emitted when `batteryTempCelsius >= autovault.maintenance.critical-battery-temp-celsius` (default `55.0 °C`).

## 3. Automated Maintenance Holds & Preventive Intervals (`MaintenanceService`)
`TelemetryMaintenanceEventListener` subscribes to telemetry domain events:
- **Critical Faults & Thermal Alerts:** Immediately places the vehicle into `MAINTENANCE_HOLD` and opens an idempotent `DIAGNOSTIC_FAULT` or `THERMAL_INSPECTION` `WorkOrder` (no duplicate open work orders of the same type per VIN).
- **Preventive Service Interval:**
  - Configured via `autovault.maintenance.preventive-interval-km` (default `15,000 km`).
  - `nextPreventiveServiceDueKm(vin) = lastCompletedPreventiveOdometerKm + 15,000` (baseline `0 km` prior to first service).
  - Reaching or exceeding `nextPreventiveServiceDueKm` opens a `PREVENTIVE_SERVICE` `WorkOrder` and transitions the vehicle to `MAINTENANCE_HOLD`.
- **Safety Recalls (`SafetyRecall`):**
  - Can target either an exact `Vin` or an entire vehicle `model` (case-insensitive).
  - Issuing a recall opens `SAFETY_RECALL` work orders and places all matching non-decommissioned fleet vehicles into `MAINTENANCE_HOLD`.

## 4. Work-Order Lifecycle (`WorkOrderStatus`)
Work orders strictly follow `OPEN -> IN_PROGRESS -> COMPLETED`:
- Skipping `IN_PROGRESS` (`OPEN -> COMPLETED`) or reopening `COMPLETED` raises `InvalidStateTransitionException` (`HTTP 409`).
- Completing a `WorkOrder` automatically releases the vehicle from `MAINTENANCE_HOLD` back to `AVAILABLE` **if and only if**:
  1. Zero `OPEN` or `IN_PROGRESS` work orders remain for that VIN, **and**
  2. Zero active `SafetyRecall` records apply to that VIN or vehicle model.
- `POST_TRIP_DAMAGE` work orders may carry a positive `customerChargeUsd` (`Money`) linked via `relatedTripId` for downstream aggregation by `billing`.

## 5. Dispatch Readiness Gate
`MaintenanceService.assertDispatchEligible(vehicle, plannedTripKm)` rejects dispatch when:
1. Vehicle is in `MAINTENANCE_HOLD`,
2. An active `SafetyRecall` applies to the vehicle's VIN or model,
3. Any `OPEN` or `IN_PROGRESS` `WorkOrder` exists for the VIN, or
4. `currentOdometerKm + plannedTripKm >= nextPreventiveServiceDueKm(vin)`.
