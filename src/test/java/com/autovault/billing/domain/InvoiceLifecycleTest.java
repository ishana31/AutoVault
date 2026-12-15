package com.autovault.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autovault.shared.domain.Money;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.InvalidStateTransitionException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InvoiceLifecycleTest {

    @Test
    void enforcesDraftToIssuedToDisputedAndPaidSettlementTransitions() {
        Invoice invoice = new Invoice(
            "INV-1001-ABCDEF",
            UUID.randomUUID(),
            "CTR-ACME-01",
            Vin.of("5YJ3E1EA2KF317000"),
            List.of(new InvoiceLineItem(
                LineItemCategory.BASE_DURATION,
                "Base rental",
                BigDecimal.valueOf(5),
                Money.usd("125.00"))),
            Money.usd("125.00"),
            Money.zeroUsd(),
            Money.usd("125.00"),
            Instant.now());

        assertThat(invoice.getStatus()).isEqualTo(InvoiceStatus.DRAFT);

        // Cannot pay DRAFT before issuing
        assertThatThrownBy(() -> invoice.markPaid("ACH-999", Instant.now()))
            .isInstanceOf(InvalidStateTransitionException.class)
            .hasMessageContaining("from DRAFT to PAID");

        invoice.issue(Instant.now());
        assertThat(invoice.getStatus()).isEqualTo(InvoiceStatus.ISSUED);

        invoice.raiseDispute("Questioning idle minutes");
        assertThat(invoice.getStatus()).isEqualTo(InvoiceStatus.DISPUTED);

        invoice.issue(Instant.now());
        invoice.markPaid("WIRE-2026-8841", Instant.now());
        assertThat(invoice.getStatus()).isEqualTo(InvoiceStatus.PAID);

        // Terminal state cannot re-dispute
        assertThatThrownBy(() -> invoice.raiseDispute("Late dispute"))
            .isInstanceOf(InvalidStateTransitionException.class);
    }
}
