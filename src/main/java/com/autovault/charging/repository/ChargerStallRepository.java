package com.autovault.charging.repository;

import com.autovault.charging.domain.ChargerStall;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChargerStallRepository extends JpaRepository<ChargerStall, UUID> {

    List<ChargerStall> findByDepotId(UUID depotId);

    Optional<ChargerStall> findByDepotIdAndStallNumberIgnoreCase(UUID depotId, String stallNumber);

    boolean existsByDepotIdAndStallNumberIgnoreCase(UUID depotId, String stallNumber);
}
