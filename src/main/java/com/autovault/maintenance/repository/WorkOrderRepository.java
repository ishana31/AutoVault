package com.autovault.maintenance.repository;

import com.autovault.maintenance.domain.WorkOrder;
import com.autovault.maintenance.domain.WorkOrderStatus;
import com.autovault.maintenance.domain.WorkOrderType;
import com.autovault.shared.domain.Vin;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WorkOrderRepository extends JpaRepository<WorkOrder, UUID> {

    List<WorkOrder> findByVinOrderByCreatedAtDesc(Vin vin);

    List<WorkOrder> findByVinAndStatusIn(Vin vin, Collection<WorkOrderStatus> statuses);

    boolean existsByVinAndTypeAndStatusIn(
        Vin vin, WorkOrderType type, Collection<WorkOrderStatus> statuses);

    List<WorkOrder> findByVinAndTypeAndStatusOrderByCompletedAtDesc(
        Vin vin, WorkOrderType type, WorkOrderStatus status);

    List<WorkOrder> findByRelatedTripId(UUID relatedTripId);
}
