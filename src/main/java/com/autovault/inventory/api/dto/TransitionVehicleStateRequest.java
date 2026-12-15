package com.autovault.inventory.api.dto;

import com.autovault.inventory.domain.VehicleLifecycleState;
import jakarta.validation.constraints.NotNull;

public record TransitionVehicleStateRequest(
    @NotNull(message = "Target lifecycle state is required")
    VehicleLifecycleState targetState,
    String reason
) {
}
