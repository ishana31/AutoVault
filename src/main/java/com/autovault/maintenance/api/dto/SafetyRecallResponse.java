package com.autovault.maintenance.api.dto;

import com.autovault.maintenance.domain.SafetyRecall;
import java.time.Instant;
import java.util.UUID;

public record SafetyRecallResponse(
    UUID id,
    String recallCode,
    String targetModel,
    String targetVin,
    String description,
    boolean active,
    Instant issuedAt,
    Instant resolvedAt
) {

    public static SafetyRecallResponse from(SafetyRecall recall) {
        return new SafetyRecallResponse(
            recall.getId(),
            recall.getRecallCode(),
            recall.getTargetModel(),
            recall.getTargetVin() != null ? recall.getTargetVin().value() : null,
            recall.getDescription(),
            recall.isActive(),
            recall.getIssuedAt(),
            recall.getResolvedAt()
        );
    }
}
