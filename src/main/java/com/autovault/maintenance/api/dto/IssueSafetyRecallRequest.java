package com.autovault.maintenance.api.dto;

import jakarta.validation.constraints.NotBlank;

public record IssueSafetyRecallRequest(
    @NotBlank(message = "Recall code is required")
    String recallCode,
    String targetModel,
    String targetVin,
    @NotBlank(message = "Description is required")
    String description
) {
}
