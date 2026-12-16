# AutoVault Platform

Enterprise **Electric Vehicle (EV) Fleet Management System** built on **Java 21** and **Spring Boot 3.3**, architected as a clean, strictly acyclic Modular Monolith with rich domain invariants, state machines, cross-module orchestration, and living engineering specifications.

---

## 1. Architecture & Domain Modules (`com.autovault.*`)

AutoVault comprises **9 interconnected domain modules** inside a single transactional deployment unit (see [ADR-001](docs/adr/ADR-001-modular-monolith-boundaries.md)):

```mermaid
flowchart TD
    analytics["analytics\n(Fleet Readiness & Utilization Snapshots)"]
    billing["billing\n(Itemized Multi-Leg Invoices & SLA Credits)"]
    dispatch["dispatch\n(Reservations, Emergency Swaps & Range Policy)"]
    contracts["contracts\n(Corporate Accounts, SLAs & Tariffs)"]
    charging["charging\n(Depots, Stalls & kW Load Balancer)"]
    maintenance["maintenance\n(Preventive 15k km, Recalls & Work Orders)"]
    telemetry["telemetry\n(Heartbeats, SoC & Fault/Thermal Events)"]
    inventory["inventory\n(Fleet Registry & Lifecycle State Machine)"]
    shared["shared\n(ISO-3779 Vin, Money, TimeWindow, ProblemDetail)"]

    analytics --> inventory
    analytics --> telemetry
    analytics --> maintenance
    analytics --> dispatch
    analytics --> charging
    billing --> contracts
    billing --> dispatch
    billing --> charging
    billing --> maintenance
    dispatch --> contracts
    dispatch --> inventory
    dispatch --> telemetry
    dispatch --> maintenance
    maintenance -. "@EventListener" .-> telemetry
    maintenance --> inventory
    telemetry --> inventory
    charging --> inventory
    contracts --> inventory
    inventory --> shared
    telemetry --> shared
    maintenance --> shared
    charging --> shared
    contracts --> shared
    dispatch --> shared
    billing --> shared
```

| Module | Key Aggregates & Domain Rules | Living Specification |
| :--- | :--- | :--- |
| `shared` | `Vin` (17-char ISO-3779 Modulo-11 check digit), `Money` (`BigDecimal` scale 2 `HALF_UP`, currency safety), `TimeWindow` (half-open overlap & duration math), RFC 7807 `GlobalExceptionHandler` | `specs/inventory-and-vin-rules.md` |
| `inventory` | `Vehicle` registry (`COMPACT`, `SUV`, `CARGO_VAN`), monotonic odometer guard, guarded `VehicleLifecycleState` (`ONBOARDING -> AVAILABLE <-> RESERVED -> IN_TRANSIT -> CHARGING / AVAILABLE`, `MAINTENANCE_HOLD`, `DECOMMISSIONED`) | `specs/inventory-and-vin-rules.md` |
| `telemetry` | `VehicleTelemetrySnapshot`, sensor bounds, monotonic odometer sync, Spring domain events for critical fault prefixes (`BMS_`, `HV_`, `INV_`, `BRAKE_`, `THERMAL_`) and thermal spikes (`>= 55 °C`) | `specs/telemetry-and-maintenance-holds.md` |
| `maintenance` | Automated event-driven & emergency-swap `MAINTENANCE_HOLD`, `15,000 km` preventive service intervals, VIN/model `SafetyRecall` holds, `WorkOrder` (`OPEN -> IN_PROGRESS -> COMPLETED`), post-trip & swap `DRIVER_DAMAGE` charges | `specs/telemetry-and-maintenance-holds.md` |
| `charging` | `ChargingDepot`, `ChargerStall`, `ChargingSession` (`PLUGGED_IN -> CHARGING -> COMPLETED`), `DepotLoadBalancer` proportional kW curtailment capped strictly at site transformer capacity, post-charge idle grace (`15 min`) | `specs/charging-and-load-balancing.md` |
| `contracts` | `FleetContract`, `SlaTier` (`STANDARD`, `PRIORITY`, `DEDICATED`), allowed vehicle classes, contract windows, daily/hourly capped base rates, mileage allowances, kWh tariffs, loyalty discounts | `specs/contracts-and-billing-tariffs.md` |
| `dispatch` | `TripReservation` (`REQUESTED -> RESERVED -> DISPATCHED -> COMPLETED / CANCELLED`), 5-gate orchestration, `RangeValidationPolicy` (`15%` SoC floor + `20%` buffer, [ADR-002](docs/adr/ADR-002-ev-dispatch-safety-buffers.md)), `EmergencySwapService` (max 2 swaps, SLA auto-upgrade, 4-key candidate comparator, `VehicleSwapRecord`) | `specs/dispatch-and-range-validation.md` |
| `analytics` | `FleetAnalyticsService` real-time fleet readiness snapshot aggregating lifecycle state counts, dispatch readiness %, average SoC, maintenance holds, active recalls, active trips, charging sessions, swap counts, and per-class breakdown | `specs/dispatch-and-range-validation.md` |
| `billing` | `Invoice` (`DRAFT -> ISSUED -> PAID / DISPUTED`), multi-leg mileage aggregation at original booked class tariff, SLA fee, charging energy/idle, late penalties, maintenance/swap damage, tier discounts, and `SLA_DISRUPTION_CREDIT` | `specs/contracts-and-billing-tariffs.md` |

---

## 2. REST API Summary

All endpoints return JSON and standardize errors via RFC 7807 `ProblemDetail` (`400` bean validation, `404` resource not found, `409` state transition or concurrency/schedule conflict, `422` domain rule violation).

- **Inventory (`/api/v1/vehicles`):**
  - `POST /api/v1/vehicles` — Register vehicle (`ONBOARDING`)
  - `GET /api/v1/vehicles?vehicleClass=&status=` — List fleet vehicles
  - `GET /api/v1/vehicles/{vin}` — Get vehicle by VIN
  - `POST /api/v1/vehicles/{vin}/activate` — Commission vehicle (`AVAILABLE`)
  - `POST /api/v1/vehicles/{vin}/transitions` — Transition vehicle lifecycle state
- **Telemetry (`/api/v1/telemetry`):**
  - `POST /api/v1/telemetry/heartbeats` — Ingest telemetry heartbeat & trigger alert events
  - `GET /api/v1/telemetry/vehicles/{vin}/latest` — Latest vehicle telemetry snapshot
- **Maintenance (`/api/v1/maintenance`):**
  - `POST /api/v1/maintenance/work-orders` — Open manual or post-trip damage work order
  - `POST /api/v1/maintenance/work-orders/{id}/start` — Start work order (`IN_PROGRESS`)
  - `POST /api/v1/maintenance/work-orders/{id}/complete` — Complete work order & release hold if clear
  - `GET /api/v1/maintenance/vehicles/{vin}/work-orders` — List vehicle work orders
  - `POST /api/v1/maintenance/recalls` / `POST /api/v1/maintenance/recalls/{code}/resolve` — Manage safety recalls
- **Charging (`/api/v1/charging`):**
  - `POST /api/v1/charging/depots` & `POST /api/v1/charging/depots/{depotCode}/stalls` — Register depot & stalls
  - `POST /api/v1/charging/sessions` — Plug in vehicle
  - `POST /api/v1/charging/sessions/{id}/start` — Begin charging & rebalance depot kW
  - `POST /api/v1/charging/sessions/{id}/complete` — Complete session, record kWh & idle minutes, rebalance depot
  - `GET /api/v1/charging/depots/{depotCode}/active-sessions` — Active sessions & live kW allocations
- **Contracts (`/api/v1/contracts`):**
  - `POST /api/v1/contracts`, `GET /api/v1/contracts/{contractNumber}`, `POST /api/v1/contracts/{contractNumber}/suspend`
- **Dispatch (`/api/v1/dispatch`):**
  - `POST /api/v1/dispatch/reservations` — Validate all 5 cross-module gates & reserve vehicle
  - `POST /api/v1/dispatch/reservations/{id}/dispatch` — Re-verify readiness & release vehicle (`IN_TRANSIT`)
  - `POST /api/v1/dispatch/reservations/{id}/complete` — Complete trip & record single- or multi-leg driven km / late minutes
  - `POST /api/v1/dispatch/reservations/{id}/cancel` — Cancel reservation
  - `POST /api/v1/dispatch/reservations/{id}/swap-vehicle` — Execute atomic mid-trip emergency vehicle swap (max 2 per reservation; `422` on 3rd)
  - `GET /api/v1/dispatch/reservations/{id}/swaps` — List ordered `VehicleSwapRecord` audit history for a reservation
  - `GET /api/v1/dispatch/reservations/{id}/swap-candidates?currentOdometerKm=` — Rank eligible replacement vehicles by 4-key comparator & SLA upgrade policy
  - `GET /api/v1/dispatch/reservations/{id}` & `GET /api/v1/dispatch/reservations?contractNumber=`
- **Fleet Analytics (`/api/v1/fleet/analytics`):**
  - `GET /api/v1/fleet/analytics/readiness` — Real-time fleet readiness snapshot (lifecycle states, average SoC, maintenance holds, recalls, active trips, swaps, per-class breakdown)
- **Billing (`/api/v1/billing/invoices`):**
  - `POST /api/v1/billing/invoices/trips/{tripId}` — Generate itemized `DRAFT` invoice for completed trip
  - `POST /api/v1/billing/invoices/{id}/issue`, `/pay`, `/dispute`
  - `GET /api/v1/billing/invoices/{id}` & `GET /api/v1/billing/invoices?contractNumber=`

---

## 3. Build, Test & Run Locally

Zero external database or infrastructure setup is required (configured with in-memory H2 for both runtime and tests).

```bash
# Linux / macOS / GitHub Actions
./mvnw -B clean test-compile
./mvnw -B clean test
./mvnw spring-boot:run
```

```powershell
# Windows PowerShell / CMD
.\mvnw.cmd -B clean test-compile
.\mvnw.cmd -B clean test
.\mvnw.cmd spring-boot:run
```

---

## 4. Codev Autonomous Engineering Integration

- **Configuration:** [`.codev.yml`](.codev.yml) defines allowed Jira project keys (`AUTO`), strict repo-affinity keywords, sibling mobile repositories, and living documentation paths (`README.md`, `specs/**/*.md`, `docs/**/*.md`).
- **GitHub Actions Trigger:** [`.github/workflows/codev.yml`](.github/workflows/codev.yml) supports manual dispatch, `/codev` or `/factory` PR/issue slash commands, and `codev:run` issue labels.
- **Demo Backlog:** See [`docs/DEMO_JIRA_BACKLOG.md`](docs/DEMO_JIRA_BACKLOG.md) for `AUTO-1` through `AUTO-6`.
