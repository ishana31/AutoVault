# Specification: Fleet Inventory & ISO-3779 VIN Rules

## 1. Scope & Ownership
- **Modules:** `com.autovault.shared.domain.Vin`, `com.autovault.inventory`
- **Primary Aggregates & Services:** `Vehicle`, `VehicleLifecycleState`, `VehicleInventoryService`, `VehicleInventoryController`

## 2. ISO-3779 VIN Validation (`Vin`)
Every fleet vehicle across AutoVault is uniquely identified by an immutable 17-character Vehicle Identification Number (`Vin`).

1. **Normalization:** Leading/trailing whitespace is trimmed and lowercase letters are normalized to uppercase (`Locale.ROOT`).
2. **Length & Alphabet:**
   - Must be exactly `17` characters.
   - Only ASCII digits `0-9` and letters `A-Z` are permitted, **excluding `I`, `O`, and `Q`**.
3. **Modulo-11 Check Digit (Position 9 / Index 8):**
   - Alphabetic characters are transliterated per ISO-3779 / FMVSS 115 (`A=1..H=8`, `J=1..N=5`, `P=7`, `R=9`, `S=2..Z=9`).
   - Position weights for indices `0..16`: `[8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2]`.
   - Remainder `weightedSum % 11` determines position 9: `0..9` map to `'0'..'9'`, and `10` maps to `'X'`.
   - Any mismatch raises `DomainRuleViolationException` (`HTTP 422 Unprocessable Entity`).

## 3. Fleet Vehicle Invariants (`Vehicle`)
- **Vehicle Classes (`VehicleClass`):** `COMPACT`, `SUV`, `CARGO_VAN`.
- **Battery & Efficiency:**
  - `batteryCapacityKwh > 0` (scale 2, `HALF_UP`).
  - `efficiencyKmPerKwh > 0` (scale 2, `HALF_UP`).
  - Theoretical full-charge range: $\text{fullChargeRangeKm} = \text{batteryCapacityKwh} \times \text{efficiencyKmPerKwh}$.
  - Estimated range at State-of-Charge (`SoC %`):
    $$\text{estimatedRangeKm} = \left(\text{batteryCapacityKwh} \times \frac{\text{SoC}}{100}\right) \times \text{efficiencyKmPerKwh}$$
- **Monotonic Odometer:** `currentOdometerKm >= 0`. Any attempt to record an odometer reading strictly lower than `currentOdometerKm` raises `DomainRuleViolationException`.
- **Uniqueness:** Registering an already-existing VIN raises `ResourceConflictException` (`HTTP 409 Conflict`).

## 4. Lifecycle State Machine (`VehicleLifecycleState`)
Vehicles start in `ONBOARDING` upon registration and strictly enforce the transition matrix below:

| Current State | Permitted Target States |
| :--- | :--- |
| `ONBOARDING` | `AVAILABLE`, `MAINTENANCE_HOLD`, `DECOMMISSIONED` |
| `AVAILABLE` | `RESERVED`, `CHARGING`, `MAINTENANCE_HOLD`, `DECOMMISSIONED` |
| `RESERVED` | `AVAILABLE`, `IN_TRANSIT`, `MAINTENANCE_HOLD` |
| `IN_TRANSIT` | `AVAILABLE`, `CHARGING`, `MAINTENANCE_HOLD` |
| `CHARGING` | `AVAILABLE`, `MAINTENANCE_HOLD` |
| `MAINTENANCE_HOLD` | `AVAILABLE`, `CHARGING`, `DECOMMISSIONED` |
| `DECOMMISSIONED` | *(Terminal — no outgoing transitions permitted)* |

Illegal transitions throw `InvalidStateTransitionException` (`HTTP 409 Conflict`). Placing a vehicle on `MAINTENANCE_HOLD` records `holdReason`; transitioning out of `MAINTENANCE_HOLD` clears `holdReason`.

## 5. REST API Endpoints
- `POST /api/v1/vehicles` — Onboard a vehicle (`201 Created`).
- `GET /api/v1/vehicles?vehicleClass=&status=` — Query fleet vehicles (`200 OK`).
- `GET /api/v1/vehicles/{vin}` — Fetch single vehicle (`200 OK` / `404 Not Found`).
- `POST /api/v1/vehicles/{vin}/activate` — Transition `ONBOARDING -> AVAILABLE` (`200 OK`).
- `POST /api/v1/vehicles/{vin}/transitions` — Execute guarded lifecycle transition (`200 OK` / `409 Conflict`).
