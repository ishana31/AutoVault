package com.autovault.dispatch.repository;

import com.autovault.dispatch.domain.TripReservation;
import com.autovault.dispatch.domain.TripStatus;
import com.autovault.shared.domain.Vin;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TripReservationRepository extends JpaRepository<TripReservation, UUID> {

    List<TripReservation> findByVinAndStatusIn(Vin vin, Collection<TripStatus> statuses);

    List<TripReservation> findByContractNumberIgnoreCaseOrderByCreatedAtDesc(String contractNumber);
}
