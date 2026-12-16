package com.autovault.dispatch.repository;

import com.autovault.dispatch.domain.VehicleSwapRecord;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VehicleSwapRecordRepository extends JpaRepository<VehicleSwapRecord, UUID> {

    List<VehicleSwapRecord> findByReservationIdOrderBySwapSequenceAsc(UUID reservationId);

    long countByReservationId(UUID reservationId);
}
