# Specification: Corporate Contracts, Tariffs & Itemized Billing

## 1. Scope & Ownership
- **Modules:** `com.autovault.contracts`, `com.autovault.billing`
- **Cross-Module Collaborators:** Aggregates completed trip metrics from `dispatch`, charging kWh and idle minutes from `charging`, and post-trip inspection/damage work orders from `maintenance`.

## 2. Corporate Fleet Contracts & SLA Tiers (`FleetContract`, `SlaTier`)
Each corporate contract binds a `customerAccountCode`, validity `TimeWindow`, permitted `Set<VehicleClass>`, rate card, and `SlaTier`:

| SLA Tier | Tier Discount % (`rental + mileage`) | Per-Trip SLA Assurance Fee |
| :--- | :--- | :--- |
| `STANDARD` | `0.00%` | `$0.00` |
| `PRIORITY` | `5.00%` | `$15.00` |
| `DEDICATED` | `12.00%` | `$35.00` |

## 3. Itemized Invoice Calculation (`InvoiceGenerationService`)
Invoices can only be generated once a `TripReservation` reaches `COMPLETED` (at most one invoice per `tripId`; duplicates raise `HTTP 409 Conflict`).

1. **Billable Duration (`BASE_DURATION`):**
   - `billableHours = ceilingHours(plannedStart, max(plannedEnd, actualReturnAt))` (minimum `1` hour).
   - `fullDays = billableHours / 24`, `remHours = billableHours % 24`.
   - $\text{baseCharge} = (\text{fullDays} \times \text{dailyBaseRate}) + \min(\text{dailyBaseRate}, \text{remHours} \times \text{hourlyBaseRate})$.
2. **Mileage Overage (`MILEAGE_OVERAGE`):**
   - If `actualDrivenKm > includedKmAllowance`, $\text{overageCharge} = (\text{actualDrivenKm} - \text{includedKmAllowance}) \times \text{overagePerKmRate}$.
3. **SLA Assurance Fee (`SLA_FEE`):** Added per `SlaTier` table above when positive.
4. **Charging Energy (`CHARGING_ENERGY`):**
   - Sums `energyDeliveredKwh` across all `COMPLETED` `ChargingSession`s where `relatedTripId == tripId`, multiplied by `contract.chargingPerKwhRate`.
5. **Post-Charge Idle Fee (`CHARGING_IDLE_FEE`):**
   - Sums `billableIdleMinutes` across trip charging sessions, multiplied by `autovault.charging.idle-fee-per-minute-usd` (`$0.40/min` after `15` min grace).
6. **Late Return Penalty (`LATE_RETURN_PENALTY`):**
   - `trip.lateReturnMinutes * autovault.billing.late-return-fee-per-minute-usd` (`$0.75/min`).
7. **Post-Trip Damage / Inspection (`MAINTENANCE_DAMAGE`):**
   - Sums `customerCharge` across all `WorkOrder`s linked to `relatedTripId == tripId`.
8. **SLA Loyalty Discount (`TIER_DISCOUNT`) & Net Total:**
   - $\text{discountAmount} = (\text{baseCharge} + \text{mileageOverage}) \times \frac{\text{tierDiscountPercent}}{100}$ (`HALF_UP`, scale 2).
   - $\text{totalAmount} = \max(\$0.00, \text{grossSubtotal} - \text{discountAmount})$.

## 4. Settlement Lifecycle (`InvoiceStatus`)
`DRAFT -> ISSUED -> PAID / DISPUTED` (`DISPUTED` may transition back to `ISSUED` or directly to `PAID`; `PAID` is terminal). Paying an invoice requires a non-blank `paymentReference`.

## 5. Multi-Leg & Swap Disruption Billing
For trips with one or more mid-trip emergency vehicle swaps (`VehicleSwapRecord`), `InvoiceGenerationService` produces a single consolidated multi-leg invoice:
- **Rate Protection on Operational Auto-Upgrades:** Base rental charges preserve the original reservation rate when an operational swap upgrades the replacement vehicle class.
- **Multi-Leg Mileage Aggregation:** Driven distance is aggregated across all trip legs before evaluating `includedKmAllowance` and `overagePerKmRate`.
- **Multi-Vehicle Charging & Damage Aggregation:** Completed charging sessions (energy and billable idle minutes) and post-trip maintenance damage work orders are aggregated across all vehicles assigned during the trip (`relatedTripId == tripId`).
- **SLA Roadside Disruption Credits:** Eligible roadside swap disruptions apply SLA disruption credits to the consolidated invoice.
