package com.autovault.billing.repository;

import com.autovault.billing.domain.Invoice;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InvoiceRepository extends JpaRepository<Invoice, UUID> {

    boolean existsByTripId(UUID tripId);

    Optional<Invoice> findByTripId(UUID tripId);

    List<Invoice> findByContractNumberIgnoreCaseOrderByCreatedAtDesc(String contractNumber);
}
