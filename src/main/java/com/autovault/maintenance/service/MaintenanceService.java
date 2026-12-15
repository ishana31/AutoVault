package com.autovault.maintenance.service;

import com.autovault.inventory.domain.Vehicle;
import com.autovault.inventory.domain.VehicleLifecycleState;
import com.autovault.inventory.service.VehicleInventoryService;
import com.autovault.maintenance.api.dto.CompleteWorkOrderRequest;
import com.autovault.maintenance.api.dto.CreateWorkOrderRequest;
import com.autovault.maintenance.api.dto.IssueSafetyRecallRequest;
import com.autovault.maintenance.domain.SafetyRecall;
import com.autovault.maintenance.domain.WorkOrder;
import com.autovault.maintenance.domain.WorkOrderStatus;
import com.autovault.maintenance.domain.WorkOrderType;
import com.autovault.maintenance.repository.SafetyRecallRepository;
import com.autovault.maintenance.repository.WorkOrderRepository;
import com.autovault.shared.domain.Money;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import com.autovault.shared.exception.ResourceConflictException;
import com.autovault.shared.exception.ResourceNotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MaintenanceService {

    private static final Set<WorkOrderStatus> BLOCKING_STATUSES =
        EnumSet.of(WorkOrderStatus.OPEN, WorkOrderStatus.IN_PROGRESS);

    private final WorkOrderRepository workOrderRepository;
    private final SafetyRecallRepository safetyRecallRepository;
    private final VehicleInventoryService inventoryService;
    private final BigDecimal preventiveIntervalKm;

    public MaintenanceService(
            WorkOrderRepository workOrderRepository,
            SafetyRecallRepository safetyRecallRepository,
            VehicleInventoryService inventoryService,
            @Value("${autovault.maintenance.preventive-interval-km:15000}")
            BigDecimal preventiveIntervalKm) {
        this.workOrderRepository = workOrderRepository;
        this.safetyRecallRepository = safetyRecallRepository;
        this.inventoryService = inventoryService;
        this.preventiveIntervalKm = preventiveIntervalKm;
    }

    @Transactional
    public WorkOrder createWorkOrder(CreateWorkOrderRequest request) {
        Vin vin = Vin.of(request.vin());
        Vehicle vehicle = inventoryService.getByVin(vin);
        Money customerCharge = request.customerChargeUsd() != null
            ? Money.usd(request.customerChargeUsd())
            : Money.zeroUsd();

        WorkOrder workOrder = new WorkOrder(
            vin,
            request.type(),
            vehicle.getCurrentOdometerKm(),
            customerCharge,
            request.relatedTripId(),
            request.summary(),
            Instant.now());
        WorkOrder saved = workOrderRepository.save(workOrder);

        if (vehicle.getStatus() != VehicleLifecycleState.DECOMMISSIONED) {
            inventoryService.placeOnMaintenanceHold(vin, request.summary());
        }
        return saved;
    }

    @Transactional
    public WorkOrder openAutomatedHoldWorkOrder(
            Vin vin, WorkOrderType type, BigDecimal odometerKm, String reason) {
        Vehicle vehicle = inventoryService.getByVin(vin);
        if (vehicle.getStatus() == VehicleLifecycleState.DECOMMISSIONED) {
            return null;
        }
        inventoryService.placeOnMaintenanceHold(vin, reason);

        if (workOrderRepository.existsByVinAndTypeAndStatusIn(vin, type, BLOCKING_STATUSES)) {
            return workOrderRepository.findByVinAndStatusIn(vin, BLOCKING_STATUSES).stream()
                .filter(wo -> wo.getType() == type)
                .findFirst()
                .orElseThrow();
        }

        WorkOrder workOrder = new WorkOrder(
            vin,
            type,
            odometerKm,
            Money.zeroUsd(),
            null,
            reason,
            Instant.now());
        return workOrderRepository.save(workOrder);
    }

    @Transactional
    public void evaluatePreventiveMileageThreshold(Vin vin, BigDecimal currentOdometerKm) {
        BigDecimal nextDueKm = nextPreventiveServiceDueKm(vin);
        if (currentOdometerKm.compareTo(nextDueKm) >= 0) {
            openAutomatedHoldWorkOrder(
                vin,
                WorkOrderType.PREVENTIVE_SERVICE,
                currentOdometerKm,
                "Preventive maintenance threshold reached at %s km (due at %s km)"
                    .formatted(currentOdometerKm, nextDueKm));
        }
    }

    @Transactional
    public SafetyRecall issueSafetyRecall(IssueSafetyRecallRequest request) {
        if (safetyRecallRepository.existsByRecallCodeIgnoreCase(request.recallCode().trim())) {
            throw new ResourceConflictException(
                "Safety recall code already exists: " + request.recallCode());
        }
        Vin targetVin = (request.targetVin() != null && !request.targetVin().isBlank())
            ? Vin.of(request.targetVin())
            : null;
        SafetyRecall recall = new SafetyRecall(
            request.recallCode(),
            request.targetModel(),
            targetVin,
            request.description(),
            Instant.now());
        SafetyRecall saved = safetyRecallRepository.save(recall);

        String holdMessage = "Safety recall %s: %s".formatted(saved.getRecallCode(), saved.getDescription());
        if (targetVin != null) {
            Vehicle vehicle = inventoryService.getByVin(targetVin);
            openAutomatedHoldWorkOrder(
                targetVin, WorkOrderType.SAFETY_RECALL, vehicle.getCurrentOdometerKm(), holdMessage);
        }
        if (saved.getTargetModel() != null) {
            for (Vehicle vehicle : inventoryService.findByModel(saved.getTargetModel())) {
                if (vehicle.getStatus() != VehicleLifecycleState.DECOMMISSIONED) {
                    openAutomatedHoldWorkOrder(
                        vehicle.getVin(),
                        WorkOrderType.SAFETY_RECALL,
                        vehicle.getCurrentOdometerKm(),
                        holdMessage);
                }
            }
        }
        return saved;
    }

    @Transactional
    public SafetyRecall resolveSafetyRecall(String recallCode) {
        SafetyRecall recall = safetyRecallRepository.findByRecallCodeIgnoreCase(recallCode)
            .orElseThrow(() -> new ResourceNotFoundException("SafetyRecall", recallCode));
        recall.markResolved(Instant.now());
        return safetyRecallRepository.save(recall);
    }

    @Transactional
    public WorkOrder startWorkOrder(UUID workOrderId) {
        WorkOrder workOrder = getWorkOrder(workOrderId);
        workOrder.startWork();
        return workOrderRepository.save(workOrder);
    }

    @Transactional
    public WorkOrder completeWorkOrder(UUID workOrderId, CompleteWorkOrderRequest request) {
        WorkOrder workOrder = getWorkOrder(workOrderId);
        Vehicle vehicle = inventoryService.getByVin(workOrder.getVin());
        BigDecimal completionOdometer = request != null && request.completionOdometerKm() != null
            ? request.completionOdometerKm()
            : vehicle.getCurrentOdometerKm();
        if (completionOdometer.compareTo(vehicle.getCurrentOdometerKm()) > 0) {
            inventoryService.synchronizeOdometer(workOrder.getVin(), completionOdometer);
        }

        workOrder.completeWork(
            completionOdometer,
            request != null ? request.resolutionNotes() : null,
            Instant.now());
        WorkOrder saved = workOrderRepository.save(workOrder);

        if (canReleaseVehicleFromHold(workOrder.getVin(), vehicle.getModel())) {
            inventoryService.releaseMaintenanceHoldIfHeld(workOrder.getVin());
        }
        return saved;
    }

    @Transactional(readOnly = true)
    public void assertDispatchEligible(Vehicle vehicle, BigDecimal plannedTripKm) {
        Vin vin = vehicle.getVin();
        if (vehicle.getStatus() == VehicleLifecycleState.MAINTENANCE_HOLD) {
            throw new DomainRuleViolationException(
                "Vehicle %s is currently on MAINTENANCE_HOLD: %s"
                    .formatted(vin, vehicle.getHoldReason()));
        }
        if (hasActiveSafetyRecall(vin, vehicle.getModel())) {
            throw new DomainRuleViolationException(
                "Vehicle %s (%s) has an active safety recall blocking dispatch"
                    .formatted(vin, vehicle.getModel()));
        }
        List<WorkOrder> openWorkOrders = workOrderRepository.findByVinAndStatusIn(vin, BLOCKING_STATUSES);
        if (!openWorkOrders.isEmpty()) {
            throw new DomainRuleViolationException(
                "Vehicle %s has %d unresolved maintenance work order(s)".formatted(vin, openWorkOrders.size()));
        }
        BigDecimal projectedOdometerKm = vehicle.getCurrentOdometerKm().add(plannedTripKm);
        BigDecimal nextDueKm = nextPreventiveServiceDueKm(vin);
        if (projectedOdometerKm.compareTo(nextDueKm) >= 0) {
            throw new DomainRuleViolationException(
                "Preventive maintenance for VIN %s is due at %s km, before projected trip completion (%s km)"
                    .formatted(vin, nextDueKm, projectedOdometerKm));
        }
    }

    @Transactional(readOnly = true)
    public BigDecimal nextPreventiveServiceDueKm(Vin vin) {
        BigDecimal baselineKm = workOrderRepository
            .findByVinAndTypeAndStatusOrderByCompletedAtDesc(
                vin, WorkOrderType.PREVENTIVE_SERVICE, WorkOrderStatus.COMPLETED)
            .stream()
            .findFirst()
            .map(WorkOrder::getCompletedAtOdometerKm)
            .orElse(BigDecimal.ZERO);
        return baselineKm.add(preventiveIntervalKm);
    }

    @Transactional(readOnly = true)
    public boolean hasActiveSafetyRecall(Vin vin, String vehicleModel) {
        return safetyRecallRepository.findByActiveTrue().stream()
            .anyMatch(recall -> recall.appliesTo(vin, vehicleModel));
    }

    @Transactional(readOnly = true)
    public Money calculateTripInspectionAndDamageCharges(UUID tripId) {
        return workOrderRepository.findByRelatedTripId(tripId).stream()
            .map(WorkOrder::getCustomerCharge)
            .reduce(Money.zeroUsd(), Money::add);
    }

    @Transactional(readOnly = true)
    public List<WorkOrder> listWorkOrdersForVehicle(Vin vin) {
        inventoryService.getByVin(vin);
        return workOrderRepository.findByVinOrderByCreatedAtDesc(vin);
    }

    @Transactional(readOnly = true)
    public WorkOrder getWorkOrder(UUID workOrderId) {
        return workOrderRepository.findById(workOrderId)
            .orElseThrow(() -> new ResourceNotFoundException("WorkOrder", workOrderId));
    }

    private boolean canReleaseVehicleFromHold(Vin vin, String model) {
        boolean hasOpenWorkOrders = !workOrderRepository.findByVinAndStatusIn(vin, BLOCKING_STATUSES).isEmpty();
        return !hasOpenWorkOrders && !hasActiveSafetyRecall(vin, model);
    }
}
