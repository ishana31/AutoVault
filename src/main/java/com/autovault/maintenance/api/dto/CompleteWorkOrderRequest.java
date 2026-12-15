package com.autovault.maintenance.api.dto;

import jakarta.validation.constraints.DecimalMin;
import java.math.BigDecimal;

public record CompleteWorkOrderRequest(
    @DecimalMin(value = "0.0", message = "Completion odometer must not be negative")
    BigDecimal completionOdometerKm,
    String resolutionNotes
) {
}
