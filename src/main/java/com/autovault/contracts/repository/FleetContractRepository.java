package com.autovault.contracts.repository;

import com.autovault.contracts.domain.FleetContract;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FleetContractRepository extends JpaRepository<FleetContract, UUID> {

    Optional<FleetContract> findByContractNumberIgnoreCase(String contractNumber);

    boolean existsByContractNumberIgnoreCase(String contractNumber);
}
