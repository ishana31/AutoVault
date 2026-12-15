package com.autovault.contracts.api.dto;

import com.autovault.contracts.domain.FleetContract;
import com.autovault.contracts.domain.SlaTier;
import com.autovault.inventory.domain.VehicleClass;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public final class ContractDtos {

    private ContractDtos() {
    }

    public record CreateContractRequest(
        @NotBlank(message = "Contract number is required")
        String contractNumber,
        @NotBlank(message = "Customer account code is required")
        String customerAccountCode,
        @NotBlank(message = "Company name is required")
        String companyName,
        @NotNull(message = "SLA tier is required")
        SlaTier slaTier,
        @NotEmpty(message = "At least one allowed vehicle class is required")
        Set<VehicleClass> allowedVehicleClasses,
        @NotNull(message = "Contract validFrom timestamp is required")
        Instant validFrom,
        @NotNull(message = "Contract validUntil timestamp is required")
        Instant validUntil,
        @NotNull(message = "Daily base rate USD is required")
        @DecimalMin(value = "0.0", message = "Daily base rate must not be negative")
        BigDecimal dailyBaseRateUsd,
        @NotNull(message = "Hourly base rate USD is required")
        @DecimalMin(value = "0.0", message = "Hourly base rate must not be negative")
        BigDecimal hourlyBaseRateUsd,
        @NotNull(message = "Included km allowance is required")
        @DecimalMin(value = "0.0", message = "Included km allowance must not be negative")
        BigDecimal includedKmAllowance,
        @NotNull(message = "Overage per-km rate USD is required")
        @DecimalMin(value = "0.0", message = "Overage per-km rate must not be negative")
        BigDecimal overagePerKmRateUsd,
        @NotNull(message = "Charging per-kWh rate USD is required")
        @DecimalMin(value = "0.0", message = "Charging per-kWh rate must not be negative")
        BigDecimal chargingPerKwhRateUsd
    ) {
    }

    public record ContractResponse(
        UUID id,
        String contractNumber,
        String customerAccountCode,
        String companyName,
        SlaTier slaTier,
        Set<VehicleClass> allowedVehicleClasses,
        Instant validFrom,
        Instant validUntil,
        BigDecimal dailyBaseRateUsd,
        BigDecimal hourlyBaseRateUsd,
        BigDecimal includedKmAllowance,
        BigDecimal overagePerKmRateUsd,
        BigDecimal chargingPerKwhRateUsd,
        BigDecimal tierDiscountPercent,
        BigDecimal slaTripFeeUsd,
        boolean suspended
    ) {
        public static ContractResponse from(FleetContract contract) {
            return new ContractResponse(
                contract.getId(),
                contract.getContractNumber(),
                contract.getCustomerAccountCode(),
                contract.getCompanyName(),
                contract.getSlaTier(),
                contract.getAllowedVehicleClasses(),
                contract.getActiveWindow().start(),
                contract.getActiveWindow().end(),
                contract.getDailyBaseRate().amount(),
                contract.getHourlyBaseRate().amount(),
                contract.getIncludedKmAllowance(),
                contract.getOveragePerKmRate().amount(),
                contract.getChargingPerKwhRate().amount(),
                contract.getSlaTier().tierDiscountPercent(),
                contract.getSlaTier().perTripSlaFee().amount(),
                contract.isSuspended());
        }
    }
}
