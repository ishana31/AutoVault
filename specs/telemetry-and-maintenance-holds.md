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

## 6. Emergency Mid-Trip Swap Holds & Work Orders (`SwapIncidentReason`)
When `EmergencySwapService.swapActiveVehicle` executes an atomic roadside vehicle swap for an active `DISPATCHED` reservation:
1. **Odometer Sync & Hold Placement:** The outgoing vehicle's odometer is synchronized via `VehicleInventoryService.synchronizeOdometer(outgoingVin, outgoingIncidentOdometerKm)` and its lifecycle state transitions immediately to `MAINTENANCE_HOLD`.
2. **Incident-Specific Work-Order Routing (linked via `relatedTripId = reservationId`):**
   - `MECHANICAL_FAULT` -> opens an automated `DIAGNOSTIC_FAULT` `WorkOrder` (`$0.00` customer charge).
   - `BATTERY_DEPLETION` -> opens an automated `DIAGNOSTIC_FAULT` `WorkOrder` (`$0.00` customer charge).
   - `THERMAL_ALERT` -> opens an automated `THERMAL_INSPECTION` `WorkOrder` (`$0.00` customer charge).
   - `DRIVER_DAMAGE` -> opens a `POST_TRIP_DAMAGE` `WorkOrder` carrying the optional driver-fault `customerChargeUsd` (`Money`), which is automatically aggregated under `MAINTENANCE_DAMAGE` during invoice generation. Assessing a positive customer charge for any non-`DRIVER_DAMAGE` reason is rejected (`HTTP 422`).
3. **Audit Linkage & Hold Release:** The created `WorkOrder.id` is persisted on the immutable `VehicleSwapRecord`. Releasing the outgoing vehicle from `MAINTENANCE_HOLD` back to `AVAILABLE` obeys the standard Section 4 completion rules (all open/in-progress work orders completed and zero active safety recalls).
