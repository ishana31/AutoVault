package com.autovault.maintenance.api.dto;

import com.autovault.maintenance.domain.WorkOrderType;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.UUID;

public record CreateWorkOrderRequest(
    @NotBlank(message = "VIN is required")
    String vin,
    @NotNull(message = "WorkOrder type is required")
    WorkOrderType type,
    @DecimalMin(value = "0.0", message = "Customer charge USD must not be negative")
    BigDecimal customerChargeUsd,
    UUID relatedTripId,
    @NotBlank(message = "Summary is required")
    String summary
) {
}
