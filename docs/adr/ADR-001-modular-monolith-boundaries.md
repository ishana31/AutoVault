# ADR-001: Acyclic Modular Monolith Boundaries & Event-Driven Decoupling

- **Status:** Accepted
- **Date:** 2026-06-01
- **Deciders:** AutoVault Platform Architecture Team

## Context
AutoVault coordinates tightly coupled EV fleet invariants across vehicle onboarding, real-time telemetry, preventive & fault maintenance, depot charging load management, corporate SLA contracts, trip dispatch, and itemized billing. Splitting these domains prematurely into distributed microservices would introduce distributed transaction hazards (e.g., partial reservation locks when battery range or safety recalls change) and operational overhead without independent scaling need. Conversely, an unstructured monolith risks circular package dependencies and anemic entities.

## Decision
We structure `com.autovault` as a **strictly acyclic Modular Monolith** composed of 8 top-level domain modules under a single Spring Boot deployment unit and ACID database transaction boundary:

```text
shared
  ▲
  ├── inventory
  │     ▲
  │     ├── telemetry ──(Spring Domain Events)──► maintenance
  │     ├── charging
  │     └── dispatch ──► { contracts, inventory, telemetry, maintenance }
  │           ▲
  └───────────┴── billing ──► { contracts, dispatch, charging, maintenance }
```

1. **Zero Circular Dependencies:** Lower-level modules (`shared`, `inventory`, `telemetry`) never import higher-level orchestrators (`dispatch`, `billing`).
2. **Domain Events for Reactive Coupling:** `telemetry` publishes immutable `DomainEvent` records (`CriticalDiagnosticFaultEvent`, `BatteryThermalAlertEvent`, `TelemetryHeartbeatIngestedEvent`) consumed by `TelemetryMaintenanceEventListener` in `maintenance`, keeping `telemetry` decoupled from work-order persistence rules.
3. **Synchronous Orchestration for Hard Safety Gates:** `DispatchService` and `InvoiceGenerationService` invoke read/command service ports directly within a `@Transactional` boundary so safety recalls, battery range checks, and reservation windows remain strongly consistent.
4. **Shared Kernel (`com.autovault.shared`):** Cross-cutting primitives (`Vin`, `Money`, `TimeWindow`, domain exceptions, RFC 7807 `ProblemDetail` translation) live in `shared` and carry zero business-specific persistence state.

## Consequences
- **Positive:** Single-JVM transactional guarantees across multi-module dispatch & billing; fast in-memory H2 integration tests; clear impact analysis in static call/import graphs (`CodeGraph`).
- **Negative / Trade-offs:** Requires discipline during code review to prevent reverse imports (e.g., `inventory` importing `dispatch`) and ensure `specs/*.md` stay synchronized when cross-module contracts evolve.
