package com.autovault.maintenance.web;

import com.autovault.maintenance.api.dto.CompleteWorkOrderRequest;
import com.autovault.maintenance.api.dto.CreateWorkOrderRequest;
import com.autovault.maintenance.api.dto.IssueSafetyRecallRequest;
import com.autovault.maintenance.api.dto.SafetyRecallResponse;
import com.autovault.maintenance.api.dto.WorkOrderResponse;
import com.autovault.maintenance.service.MaintenanceService;
import com.autovault.shared.domain.Vin;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/maintenance")
public class MaintenanceController {

    private final MaintenanceService maintenanceService;

    public MaintenanceController(MaintenanceService maintenanceService) {
        this.maintenanceService = maintenanceService;
    }

    @PostMapping("/work-orders")
    @ResponseStatus(HttpStatus.CREATED)
    public WorkOrderResponse createWorkOrder(@Valid @RequestBody CreateWorkOrderRequest request) {
        return WorkOrderResponse.from(maintenanceService.createWorkOrder(request));
    }

    @PostMapping("/work-orders/{workOrderId}/start")
    public WorkOrderResponse startWorkOrder(@PathVariable UUID workOrderId) {
        return WorkOrderResponse.from(maintenanceService.startWorkOrder(workOrderId));
    }

    @PostMapping("/work-orders/{workOrderId}/complete")
    public WorkOrderResponse completeWorkOrder(
            @PathVariable UUID workOrderId,
            @Valid @RequestBody(required = false) CompleteWorkOrderRequest request) {
        return WorkOrderResponse.from(maintenanceService.completeWorkOrder(workOrderId, request));
    }

    @GetMapping("/vehicles/{vin}/work-orders")
    public List<WorkOrderResponse> listWorkOrdersForVehicle(@PathVariable String vin) {
        return maintenanceService.listWorkOrdersForVehicle(Vin.of(vin)).stream()
            .map(WorkOrderResponse::from)
            .toList();
    }

    @PostMapping("/recalls")
    @ResponseStatus(HttpStatus.CREATED)
    public SafetyRecallResponse issueSafetyRecall(@Valid @RequestBody IssueSafetyRecallRequest request) {
        return SafetyRecallResponse.from(maintenanceService.issueSafetyRecall(request));
    }

    @PostMapping("/recalls/{recallCode}/resolve")
    public SafetyRecallResponse resolveSafetyRecall(@PathVariable String recallCode) {
        return SafetyRecallResponse.from(maintenanceService.resolveSafetyRecall(recallCode));
    }
}
