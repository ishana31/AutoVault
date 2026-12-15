package com.autovault.maintenance.api.dto;

import com.autovault.maintenance.domain.WorkOrder;
import com.autovault.maintenance.domain.WorkOrderStatus;
import com.autovault.maintenance.domain.WorkOrderType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record WorkOrderResponse(
    UUID id,
    String vin,
    WorkOrderType type,
    WorkOrderStatus status,
    UUID relatedTripId,
    BigDecimal odometerAtCreationKm,
    BigDecimal completedAtOdometerKm,
    BigDecimal customerChargeUsd,
    String summary,
    String resolutionNotes,
    Instant createdAt,
    Instant completedAt
) {

    public static WorkOrderResponse from(WorkOrder workOrder) {
        return new WorkOrderResponse(
            workOrder.getId(),
            workOrder.getVin().value(),
            workOrder.getType(),
            workOrder.getStatus(),
            workOrder.getRelatedTripId(),
            workOrder.getOdometerAtCreationKm(),
            workOrder.getCompletedAtOdometerKm(),
            workOrder.getCustomerCharge().amount(),
            workOrder.getSummary(),
            workOrder.getResolutionNotes(),
            workOrder.getCreatedAt(),
            workOrder.getCompletedAt()
        );
    }
}
