package com.autovault.charging.repository;

import com.autovault.charging.domain.ChargingSession;
import com.autovault.charging.domain.ChargingSessionState;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChargingSessionRepository extends JpaRepository<ChargingSession, UUID> {

    boolean existsByStallIdAndStateIn(UUID stallId, Collection<ChargingSessionState> states);

    List<ChargingSession> findByDepotIdAndState(UUID depotId, ChargingSessionState state);

    List<ChargingSession> findByRelatedTripIdAndState(UUID relatedTripId, ChargingSessionState state);
}
