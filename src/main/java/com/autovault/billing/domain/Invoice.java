package com.autovault.billing.domain;

import com.autovault.shared.domain.Money;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.DomainRuleViolationException;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(
    name = "fleet_invoices",
    indexes = {
        @Index(name = "idx_fleet_invoices_number", columnList = "invoice_number", unique = true),
        @Index(name = "idx_fleet_invoices_trip", columnList = "trip_id", unique = true),
        @Index(name = "idx_fleet_invoices_contract", columnList = "contract_number")
    }
)
public class Invoice {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "invoice_number", nullable = false, unique = true, updatable = false, length = 48)
    private String invoiceNumber;

    @Column(name = "trip_id", nullable = false, unique = true, updatable = false)
    private UUID tripId;

    @Column(name = "contract_number", nullable = false, updatable = false, length = 48)
    private String contractNumber;

    @Column(name = "vin", nullable = false, updatable = false, length = 17)
    private Vin vin;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private InvoiceStatus status;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "fleet_invoice_line_items", joinColumns = @JoinColumn(name = "invoice_id"))
    @OrderColumn(name = "line_order")
    private List<InvoiceLineItem> lineItems = new ArrayList<>();

    @Column(name = "gross_subtotal_usd", nullable = false, precision = 12, scale = 2)
    private BigDecimal grossSubtotalUsd;

    @Column(name = "discount_amount_usd", nullable = false, precision = 12, scale = 2)
    private BigDecimal discountAmountUsd;

    @Column(name = "total_amount_usd", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmountUsd;

    @Column(name = "payment_reference", length = 100)
    private String paymentReference;

    @Column(name = "dispute_reason", length = 300)
    private String disputeReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "issued_at")
    private Instant issuedAt;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Version
    private long version;

    protected Invoice() {
    }

    public Invoice(
            String invoiceNumber,
            UUID tripId,
            String contractNumber,
            Vin vin,
            List<InvoiceLineItem> lineItems,
            Money grossSubtotal,
            Money discountAmount,
            Money totalAmount,
            Instant createdAt) {
        if (invoiceNumber == null || invoiceNumber.isBlank()) {
            throw new DomainRuleViolationException("Invoice number must not be blank");
        }
        if (tripId == null) {
            throw new DomainRuleViolationException("Trip ID is required for invoice");
        }
        if (contractNumber == null || contractNumber.isBlank()) {
            throw new DomainRuleViolationException("Contract number is required for invoice");
        }
        if (vin == null) {
            throw new DomainRuleViolationException("VIN is required for invoice");
        }
        if (lineItems == null || lineItems.isEmpty()) {
            throw new DomainRuleViolationException("Invoice must contain at least one line item");
        }
        this.invoiceNumber = invoiceNumber.trim().toUpperCase();
        this.tripId = tripId;
        this.contractNumber = contractNumber.trim().toUpperCase();
        this.vin = vin;
        this.status = InvoiceStatus.DRAFT;
        this.lineItems = new ArrayList<>(lineItems);
        this.grossSubtotalUsd = grossSubtotal.amount();
        this.discountAmountUsd = discountAmount.amount();
        this.totalAmountUsd = totalAmount.amount();
        this.createdAt = createdAt != null ? createdAt : Instant.now();
    }

    public void issue(Instant timestamp) {
        this.status.assertTransitionAllowed(InvoiceStatus.ISSUED);
        this.status = InvoiceStatus.ISSUED;
        this.disputeReason = null;
        this.issuedAt = timestamp != null ? timestamp : Instant.now();
    }

    public void markPaid(String paymentReference, Instant timestamp) {
        this.status.assertTransitionAllowed(InvoiceStatus.PAID);
        if (paymentReference == null || paymentReference.isBlank()) {
            throw new DomainRuleViolationException("Payment reference is required to settle an invoice");
        }
        this.status = InvoiceStatus.PAID;
        this.paymentReference = paymentReference.trim();
        this.paidAt = timestamp != null ? timestamp : Instant.now();
    }

    public void raiseDispute(String reason) {
        this.status.assertTransitionAllowed(InvoiceStatus.DISPUTED);
        if (reason == null || reason.isBlank()) {
            throw new DomainRuleViolationException("Dispute reason must not be blank");
        }
        this.status = InvoiceStatus.DISPUTED;
        this.disputeReason = reason.trim();
    }

    public UUID getId() {
        return id;
    }

    public String getInvoiceNumber() {
        return invoiceNumber;
    }

    public UUID getTripId() {
        return tripId;
    }

    public String getContractNumber() {
        return contractNumber;
    }

    public Vin getVin() {
        return vin;
    }

    public InvoiceStatus getStatus() {
        return status;
    }

    public List<InvoiceLineItem> getLineItems() {
        return List.copyOf(lineItems);
    }

    public Money getGrossSubtotal() {
        return Money.usd(grossSubtotalUsd);
    }

    public Money getDiscountAmount() {
        return Money.usd(discountAmountUsd);
    }

    public Money getTotalAmount() {
        return Money.usd(totalAmountUsd);
    }

    public String getPaymentReference() {
        return paymentReference;
    }

    public String getDisputeReason() {
        return disputeReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getIssuedAt() {
        return issuedAt;
    }

    public Instant getPaidAt() {
        return paidAt;
    }
}
