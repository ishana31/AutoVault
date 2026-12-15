package com.autovault.contracts.domain;

import com.autovault.inventory.domain.VehicleClass;
import com.autovault.shared.domain.Money;
import com.autovault.shared.domain.TimeWindow;
import com.autovault.shared.exception.DomainRuleViolationException;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(
    name = "fleet_contracts",
    indexes = {
        @Index(name = "idx_fleet_contracts_number", columnList = "contract_number", unique = true),
        @Index(name = "idx_fleet_contracts_account", columnList = "customer_account_code")
    }
)
public class FleetContract {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "contract_number", nullable = false, unique = true, updatable = false, length = 48)
    private String contractNumber;

    @Column(name = "customer_account_code", nullable = false, length = 48)
    private String customerAccountCode;

    @Column(name = "company_name", nullable = false, length = 140)
    private String companyName;

    @Enumerated(EnumType.STRING)
    @Column(name = "sla_tier", nullable = false, length = 24)
    private SlaTier slaTier;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
        name = "fleet_contract_vehicle_classes",
        joinColumns = @JoinColumn(name = "contract_id")
    )
    @Enumerated(EnumType.STRING)
    @Column(name = "vehicle_class", nullable = false, length = 32)
    private Set<VehicleClass> allowedVehicleClasses = EnumSet.noneOf(VehicleClass.class);

    @Column(name = "valid_from", nullable = false)
    private Instant validFrom;

    @Column(name = "valid_until", nullable = false)
    private Instant validUntil;

    @Column(name = "daily_base_rate_usd", nullable = false, precision = 10, scale = 2)
    private BigDecimal dailyBaseRateUsd;

    @Column(name = "hourly_base_rate_usd", nullable = false, precision = 10, scale = 2)
    private BigDecimal hourlyBaseRateUsd;

    @Column(name = "included_km_allowance", nullable = false, precision = 10, scale = 2)
    private BigDecimal includedKmAllowance;

    @Column(name = "overage_per_km_rate_usd", nullable = false, precision = 10, scale = 2)
    private BigDecimal overagePerKmRateUsd;

    @Column(name = "charging_per_kwh_rate_usd", nullable = false, precision = 10, scale = 2)
    private BigDecimal chargingPerKwhRateUsd;

    @Column(name = "suspended", nullable = false)
    private boolean suspended;

    @Version
    private long version;

    protected FleetContract() {
    }

    public FleetContract(
            String contractNumber,
            String customerAccountCode,
            String companyName,
            SlaTier slaTier,
            Set<VehicleClass> allowedVehicleClasses,
            TimeWindow activeWindow,
            Money dailyBaseRate,
            Money hourlyBaseRate,
            BigDecimal includedKmAllowance,
            Money overagePerKmRate,
            Money chargingPerKwhRate) {
        if (contractNumber == null || contractNumber.isBlank()) {
            throw new DomainRuleViolationException("Contract number must not be blank");
        }
        if (customerAccountCode == null || customerAccountCode.isBlank()) {
            throw new DomainRuleViolationException("Customer account code must not be blank");
        }
        if (companyName == null || companyName.isBlank()) {
            throw new DomainRuleViolationException("Company name must not be blank");
        }
        if (slaTier == null) {
            throw new DomainRuleViolationException("SLA tier must not be null");
        }
        if (allowedVehicleClasses == null || allowedVehicleClasses.isEmpty()) {
            throw new DomainRuleViolationException("Contract must allow at least one vehicle class");
        }
        if (activeWindow == null) {
            throw new DomainRuleViolationException("Contract active TimeWindow must not be null");
        }
        requireNonNegativeUsd(dailyBaseRate, "Daily base rate");
        requireNonNegativeUsd(hourlyBaseRate, "Hourly base rate");
        requireNonNegativeUsd(overagePerKmRate, "Per-km overage rate");
        requireNonNegativeUsd(chargingPerKwhRate, "Per-kWh charging rate");
        if (includedKmAllowance == null || includedKmAllowance.compareTo(BigDecimal.ZERO) < 0) {
            throw new DomainRuleViolationException("Included km allowance must not be negative");
        }

        this.contractNumber = contractNumber.trim().toUpperCase();
        this.customerAccountCode = customerAccountCode.trim().toUpperCase();
        this.companyName = companyName.trim();
        this.slaTier = slaTier;
        this.allowedVehicleClasses = EnumSet.copyOf(allowedVehicleClasses);
        this.validFrom = activeWindow.start();
        this.validUntil = activeWindow.end();
        this.dailyBaseRateUsd = dailyBaseRate.amount();
        this.hourlyBaseRateUsd = hourlyBaseRate.amount();
        this.includedKmAllowance = includedKmAllowance.setScale(2, RoundingMode.HALF_UP);
        this.overagePerKmRateUsd = overagePerKmRate.amount();
        this.chargingPerKwhRateUsd = chargingPerKwhRate.amount();
        this.suspended = false;
    }

    public void assertCoversTrip(VehicleClass vehicleClass, TimeWindow tripWindow) {
        if (suspended) {
            throw new DomainRuleViolationException(
                "Contract %s is currently suspended".formatted(contractNumber));
        }
        if (tripWindow.start().isBefore(validFrom) || tripWindow.end().isAfter(validUntil)) {
            throw new DomainRuleViolationException(
                "Requested trip window [%s, %s) falls outside contract %s validity [%s, %s)"
                    .formatted(tripWindow.start(), tripWindow.end(), contractNumber, validFrom, validUntil));
        }
        if (!allowedVehicleClasses.contains(vehicleClass)) {
            throw new DomainRuleViolationException(
                "Vehicle class %s is not permitted under contract %s (allowed: %s)"
                    .formatted(vehicleClass, contractNumber, allowedVehicleClasses));
        }
    }

    public Money calculateDurationBaseCharge(long durationHoursCeiling) {
        long billableHours = Math.max(1L, durationHoursCeiling);
        long fullDays = billableHours / 24L;
        long remainingHours = billableHours % 24L;

        Money fullDayPart = getDailyBaseRate().multiply(fullDays);
        Money remainderHourly = getHourlyBaseRate().multiply(remainingHours);
        Money cappedRemainder = remainderHourly.greaterThan(getDailyBaseRate())
            ? getDailyBaseRate()
            : remainderHourly;
        return fullDayPart.add(cappedRemainder);
    }

    public Money calculateMileageOverageCharge(BigDecimal drivenKm) {
        if (drivenKm == null || drivenKm.compareTo(includedKmAllowance) <= 0) {
            return Money.zeroUsd();
        }
        BigDecimal overageKm = drivenKm.subtract(includedKmAllowance).setScale(2, RoundingMode.HALF_UP);
        return getOveragePerKmRate().multiply(overageKm);
    }

    public void suspend() {
        this.suspended = true;
    }

    private static void requireNonNegativeUsd(Money money, String label) {
        if (money == null || money.isNegative()) {
            throw new DomainRuleViolationException(label + " must be non-negative");
        }
        if (!Money.USD.equals(money.currency())) {
            throw new DomainRuleViolationException(label + " must be denominated in USD");
        }
    }

    public UUID getId() {
        return id;
    }

    public String getContractNumber() {
        return contractNumber;
    }

    public String getCustomerAccountCode() {
        return customerAccountCode;
    }

    public String getCompanyName() {
        return companyName;
    }

    public SlaTier getSlaTier() {
        return slaTier;
    }

    public Set<VehicleClass> getAllowedVehicleClasses() {
        return Set.copyOf(allowedVehicleClasses);
    }

    public TimeWindow getActiveWindow() {
        return TimeWindow.between(validFrom, validUntil);
    }

    public Money getDailyBaseRate() {
        return Money.usd(dailyBaseRateUsd);
    }

    public Money getHourlyBaseRate() {
        return Money.usd(hourlyBaseRateUsd);
    }

    public BigDecimal getIncludedKmAllowance() {
        return includedKmAllowance;
    }

    public Money getOveragePerKmRate() {
        return Money.usd(overagePerKmRateUsd);
    }

    public Money getChargingPerKwhRate() {
        return Money.usd(chargingPerKwhRateUsd);
    }

    public boolean isSuspended() {
        return suspended;
    }
}
