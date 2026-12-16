# Specification: Corporate Contracts, Tariffs & Itemized Billing

## 1. Scope & Ownership
- **Modules:** `com.autovault.contracts`, `com.autovault.billing`
- **Cross-Module Collaborators:** Aggregates completed trip metrics from `dispatch`, charging kWh and idle minutes from `charging`, and post-trip inspection/damage work orders from `maintenance`.

## 2. Corporate Fleet Contracts & SLA Tiers (`FleetContract`, `SlaTier`)
Each corporate contract binds a `customerAccountCode`, validity `TimeWindow`, permitted `Set<VehicleClass>`, rate card, and `SlaTier`:

| SLA Tier | Tier Discount % (`rental + mileage`) | Per-Trip SLA Assurance Fee | Per-Swap SLA Disruption Credit (`base = $25.00`) |
| :--- | :--- | :--- | :--- |
| `STANDARD` | `0.00%` | `$0.00` | `$25.00` (`1x`) |
| `PRIORITY` | `5.00%` | `$15.00` | `$50.00` (`2x`) |
| `DEDICATED` | `12.00%` | `$35.00` | `$75.00` (`3x`) |

## 3. Itemized Invoice Calculation (`InvoiceGenerationService`)
Invoices can only be generated once a `TripReservation` reaches `COMPLETED` (at most one invoice per `tripId`; duplicates raise `HTTP 409 Conflict`). Multi-leg trips resulting from mid-trip emergency vehicle swaps (`VehicleSwapRecord`) are consolidated into a single trip invoice.

1. **Billable Duration (`BASE_DURATION`):**
   - `billableHours = ceilingHours(plannedStart, max(plannedEnd, actualReturnAt))` (minimum `1` hour).
   - `fullDays = billableHours / 24`, `remHours = billableHours % 24`.
   - $\text{baseCharge} = (\text{fullDays} \times \text{dailyBaseRate}) + \min(\text{dailyBaseRate}, \text{remHours} \times \text{hourlyBaseRate})$.
   - Multi-leg trips always honor the originally booked `VehicleClass` tariff (`TripReservation.originalVehicleClass`) with zero surcharge when a `PRIORITY` or `DEDICATED` SLA auto-upgrade assigns a higher-class replacement vehicle.
2. **Mileage Overage (`MILEAGE_OVERAGE`):**
   - Uses cumulative multi-leg distance `actualDrivenKm = accumulatedPriorLegKm + finalLegDrivenKm` across all vehicle legs.
   - If `actualDrivenKm > includedKmAllowance`, $\text{overageCharge} = (\text{actualDrivenKm} - \text{includedKmAllowance}) \times \text{overagePerKmRate}$.
3. **SLA Assurance Fee (`SLA_FEE`):** Added per `SlaTier` table above when positive.
4. **Charging Energy (`CHARGING_ENERGY`):**
   - Sums `energyDeliveredKwh` across all `COMPLETED` `ChargingSession`s where `relatedTripId == tripId`, multiplied by `contract.chargingPerKwhRate`.
5. **Post-Charge Idle Fee (`CHARGING_IDLE_FEE`):**
   - Sums `billableIdleMinutes` across trip charging sessions, multiplied by `autovault.charging.idle-fee-per-minute-usd` (`$0.40/min` after `15` min grace).
6. **Late Return Penalty (`LATE_RETURN_PENALTY`):**
   - `trip.lateReturnMinutes * autovault.billing.late-return-fee-per-minute-usd` (`$0.75/min`).
7. **Post-Trip & Mid-Trip Swap Damage (`MAINTENANCE_DAMAGE`):**
   - Sums `customerCharge` across all `WorkOrder`s linked to `relatedTripId == tripId`, including `POST_TRIP_DAMAGE` work orders generated during `DRIVER_DAMAGE` mid-trip emergency swaps.
8. **SLA Loyalty Discount (`TIER_DISCOUNT`):**
   - $\text{tierDiscount} = (\text{baseCharge} + \text{mileageOverage}) \times \frac{\text{tierDiscountPercent}}{100}$ (`HALF_UP`, scale 2), recorded as a negative `TIER_DISCOUNT` line item.
9. **SLA Roadside Disruption Credit (`SLA_DISRUPTION_CREDIT`) & Net Total:**
   - Each mid-trip `VehicleSwapRecord` caused by a fleet-fault incident (`MECHANICAL_FAULT`, `BATTERY_DEPLETION`, or `THERMAL_ALERT`) qualifies for a roadside disruption credit scaled by `SlaTier` against `autovault.billing.sla-disruption-credit-base-usd` (default `$25.00`): `STANDARD` = `1x` (`$25.00`), `PRIORITY` = `2x` (`$50.00`), `DEDICATED` = `3x` (`$75.00`).
   - Swaps caused by `DRIVER_DAMAGE` are excluded from SLA disruption credits.
   - The applied credit is capped at the remaining net balance after `TIER_DISCOUNT` so the invoice never becomes negative:
     $$\text{appliedDisruptionCredit} = \min(\text{qualifyingSwaps} \times \text{tierCredit}, \max(\$0.00, \text{grossSubtotal} - \text{tierDiscount}))$$
   - Recorded as a negative `SLA_DISRUPTION_CREDIT` line item when positive; `Invoice.discountAmount = tierDiscount + appliedDisruptionCredit` and $\text{totalAmount} = \max(\$0.00, \text{grossSubtotal} - \text{discountAmount})$.

## 4. Settlement Lifecycle (`InvoiceStatus`)
`DRAFT -> ISSUED -> PAID / DISPUTED` (`DISPUTED` may transition back to `ISSUED` or directly to `PAID`; `PAID` is terminal). Paying an invoice requires a non-blank `paymentReference`.
