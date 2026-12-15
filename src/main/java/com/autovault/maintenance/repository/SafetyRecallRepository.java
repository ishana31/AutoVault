package com.autovault.maintenance.repository;

import com.autovault.maintenance.domain.SafetyRecall;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SafetyRecallRepository extends JpaRepository<SafetyRecall, UUID> {

    boolean existsByRecallCodeIgnoreCase(String recallCode);

    Optional<SafetyRecall> findByRecallCodeIgnoreCase(String recallCode);

    List<SafetyRecall> findByActiveTrue();
}
