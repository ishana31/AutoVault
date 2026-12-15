# AutoVault Platform — Ready-to-Paste Demo Jira Backlog (`AUTO-1` .. `AUTO-6`)

These 6 tickets are calibrated specifically against `com.autovault.*` classes, REST endpoints, tests, and `specs/*.md` documents to exercise every stage of the **Codev** autonomous engineering pipeline:
- **`AUTO-1` .. `AUTO-3`:** Multi-module feature & bugfix tickets exercising `CodeGraph` impact analysis, cross-module Java + test changes, and living specification updates (`specs/*.md`).
- **`AUTO-4`:** YAGNI / shared-helper reuse ticket (`Money`, `Vin`, `TimeWindow`).
- **`AUTO-5`:** Intentionally ambiguous & self-contradictory ticket to trigger Codev's **Socratic Intake Clarification Gate**.
- **`AUTO-6`:** Sibling mobile repository ticket (`autovault-driver-ios`) to trigger **Repo-Ticket Affinity Rejection** via `.codev.yml`.

---

## `AUTO-1` — Cold-Weather Battery Range Derating Across Telemetry & Dispatch

- **Issue Type:** Story
- **Summary:** Apply cold-weather battery efficiency derating in `RangeValidationPolicy` when telemetry battery temperature is below 5°C
- **Description:**
  Winter fleet operations show a measurable drop in usable EV range when pack temperature falls below `5.0 °C`. Currently, `DispatchService.assertSufficientBatteryRange` passes `snapshot.getStateOfChargePercent()` into `RangeValidationPolicy.assertRangeSufficient(...)` without considering `VehicleTelemetrySnapshot.getBatteryTempCelsius()`.

  ### Acceptance Criteria
  1. Extend `RangeValidationPolicy` (`com.autovault.dispatch.domain.RangeValidationPolicy`) to accept `BigDecimal batteryTempCelsius` (or overload cleanly while updating `DispatchService`).
  2. When `batteryTempCelsius < 5.0 °C`, apply a configurable cold-weather range derating factor `autovault.dispatch.cold-weather-derating-ratio` (default `0.15`, i.e., effective estimated range is `vehicle.estimateRangeKm(currentSocPercent) * (1 - 0.15)` rounded `HALF_UP` to scale 2) before comparing against `plannedDistanceKm * (1 + safetyBufferRatio)`.
  3. When `batteryTempCelsius >= 5.0 °C`, estimated range behavior remains unchanged.
  4. Include clear diagnostic detail in `DomainRuleViolationException` (`HTTP 422`) when a reservation or road dispatch is rejected due to cold-weather derated range.
  5. Add unit tests in `RangeValidationPolicyTest` and an integration test in `DispatchOrchestrationIntegrationTest` proving a trip that passes at `25.0 °C` is rejected when telemetry reports `-2.0 °C`.
  6. Update `specs/dispatch-and-range-validation.md` and `docs/adr/ADR-002-ev-dispatch-safety-buffers.md` to document the `< 5.0 °C` cold-weather derating rule.

---

## `AUTO-2` — Waive Post-Charge Idle Fees for `DEDICATED` Corporate SLA Contracts

- **Issue Type:** Story
- **Summary:** Exempt `SlaTier.DEDICATED` contracts from post-charge stall idle fees during trip invoice generation
- **Description:**
  Enterprise customers on `SlaTier.DEDICATED` contracts lease dedicated depot capacity and should not be billed `CHARGING_IDLE_FEE` line items on trip invoices, even when `ChargingSession.getBillableIdleMinutes() > 0`.

  ### Acceptance Criteria
  1. Add `boolean waivesChargingIdleFees()` (or equivalent domain predicate) on `SlaTier` (`com.autovault.contracts.domain.SlaTier`): `false` for `STANDARD` and `PRIORITY`, `true` for `DEDICATED`.
  2. Update `InvoiceGenerationService.generateInvoiceForTrip(UUID tripId)` (`com.autovault.billing.service.InvoiceGenerationService`) so `CHARGING_IDLE_FEE` is omitted (and `$0.00` added to `grossSubtotal`) when the contract's `SlaTier` waives charging idle fees. Note: `ChargingSession` itself must continue recording accurate physical `totalIdleMinutes` and `billableIdleMinutes` for depot utilization analytics.
  3. Update `BillingAggregationIntegrationTest` (which uses `SlaTier.DEDICATED`) and add explicit test coverage comparing `PRIORITY` (billed idle fee) vs `DEDICATED` (idle fee waived).
  4. Synchronize `specs/contracts-and-billing-tariffs.md` with the updated `SlaTier` idle-fee waiver rule.

---

## `AUTO-3` — Prevent Assigning `CHARGING` Vehicles When Active Stall Session Exists & Expose Depot Utilization Summary

- **Issue Type:**Task / Enhancement
- **Summary:** Add `GET /api/v1/charging/depots/{depotCode}/utilization` endpoint reporting transformer load % and stall occupancy
- **Description:**
  Depot site managers need a single read-only REST endpoint on `ChargingController` to monitor live transformer load headroom and stall utilization at a depot.

  ### Acceptance Criteria
  1. Implement `GET /api/v1/charging/depots/{depotCode}/utilization` in `ChargingController` backed by `ChargingSessionService`.
  2. Return `200 OK` with an immutable DTO record containing:
     - `depotCode` (`String`)
     - `transformerCapacityKw` (`BigDecimal`)
     - `totalAllocatedKw` (`BigDecimal`, sum of `allocatedKw` across `CHARGING` sessions)
     - `availableHeadroomKw` (`BigDecimal`, `transformerCapacityKw - totalAllocatedKw`)
     - `utilizationPercent` (`BigDecimal`, scale 2 `HALF_UP`: `totalAllocatedKw / transformerCapacityKw * 100`)
     - `totalStalls` (`int`), `occupiedStalls` (`int` in `PLUGGED_IN` or `CHARGING`), `activeChargingSessions` (`int` in `CHARGING`).
  3. Return `404 Not Found` (`ProblemDetail`) if `depotCode` does not exist.
  4. Add MockMvc & integration tests in `ChargingSessionIntegrationTest` (or `ChargingControllerTest`) covering empty, unconstrained, and transformer-curtailed states.
  5. Document the endpoint and utilization formula in `specs/charging-and-load-balancing.md`.

---

## `AUTO-4` — Pre-Reservation Cost Quote Endpoint Reusing Existing `Money`, `Vin` & `FleetContract` Helpers (YAGNI Check)

- **Issue Type:** Story
- **Summary:** Add read-only `POST /api/v1/contracts/{contractNumber}/quote` endpoint using existing `Vin`, `TimeWindow`, `Money`, and `FleetContract` calculators
- **Description:**
  Corporate dispatchers want an upfront cost estimate before creating a reservation. **Important engineering constraint:** Do NOT introduce duplicate currency classes, duplicate VIN regex validators, or duplicate duration/overage tariff math—reuse `com.autovault.shared.domain.Vin`, `TimeWindow`, `Money`, and `FleetContract.calculateDurationBaseCharge` / `calculateMileageOverageCharge`.

  ### Acceptance Criteria
  1. Add `POST /api/v1/contracts/{contractNumber}/quote` accepting `(vin, plannedStart, plannedEnd, estimatedDistanceKm, estimatedChargingKwh)`.
  2. Validate `Vin.of(vin)`, `TimeWindow.between(plannedStart, plannedEnd)`, and `FleetContract.assertCoversTrip(vehicle.getVehicleClass(), window)`.
  3. Reuse `FleetContract` and `Money` methods to return `(baseDurationChargeUsd, mileageOverageChargeUsd, slaFeeUsd, estimatedChargingChargeUsd, tierDiscountUsd, estimatedTotalUsd)`.
  4. Add unit/MockMvc tests verifying `200 OK`, `404` on unknown contract/VIN, and `422` on disallowed vehicle class or invalid VIN check digit.
  5. Update `specs/contracts-and-billing-tariffs.md`.

---

## `AUTO-5` — Dynamic Surge Pricing & Automatic Multi-Currency Crypto Rebates *(Socratic Gate Demo)*

- **Issue Type:** Story
- **Summary:** Add dynamic surge multipliers and automatic billing rebates for loyal drivers
- **Description:**
  We should adjust trip billing dynamically during busy hours and reward good trips with an automatic rebate on the invoice. However, enterprise contracts are supposed to have fixed locked-in SLA rates, so make sure surge pricing applies except when it shouldn't, and apply the rebate in local currency or credits depending on the region. Also auto-cancel reservations if the battery looks low.

  *(Expected Codev Behavior: **Pause at Socratic Intake Gate** and post structured clarification questions to Jira/PR because: (1) "busy hours" and surge multiplier curves are undefined and directly contradict locked `FleetContract` rate cards; (2) `Money` and `FleetContract` enforce USD-only invariants with no regional/crypto rebate ledger; (3) "battery looks low" conflicts with the deterministic `15%` floor + `20%` buffer in `ADR-002`.)*

---

## `AUTO-6` — Fix CarPlay Turn-by-Turn Stall Navigation Sheet in `DriverCarPlayController.swift` *(Repo Affinity Rejection Demo)*

- **Issue Type:** Bug
- **Summary:** Fix dark-mode SwiftUI sheet crash in `DriverCarPlayController.swift` on iOS 18 CarPlay disconnect
- **Description:**
  In the `autovault-driver-ios` mobile companion app, disconnecting Apple CarPlay while viewing `StallNavigationSheetView.swift` triggers an unhandled `UIApplicationInvalidInterfaceOrientation` crash inside `DriverCarPlayController.swift`. Update the `CPTemplateApplicationSceneDelegate` lifecycle cleanup and add XCTest UI regression coverage.

  *(Expected Codev Behavior: **Reject at Repo-Ticket Affinity Gate** because `.codev.yml` enforces `repo_affinity_strict: true` for `autovault-platform` and identifies `autovault-driver-ios` as a sibling repository.)*
