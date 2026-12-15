package com.autovault.charging.repository;

import com.autovault.charging.domain.ChargingDepot;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChargingDepotRepository extends JpaRepository<ChargingDepot, UUID> {

    Optional<ChargingDepot> findByDepotCodeIgnoreCase(String depotCode);

    boolean existsByDepotCodeIgnoreCase(String depotCode);
}
