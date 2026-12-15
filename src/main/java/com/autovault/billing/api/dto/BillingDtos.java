package com.autovault.billing.api.dto;

import com.autovault.billing.domain.Invoice;
import com.autovault.billing.domain.InvoiceLineItem;
import com.autovault.billing.domain.InvoiceStatus;
import com.autovault.billing.domain.LineItemCategory;
import jakarta.validation.constraints.NotBlank;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class BillingDtos {

    private BillingDtos() {
    }

    public record PayInvoiceRequest(
        @NotBlank(message = "Payment reference is required")
        String paymentReference
    ) {
    }

    public record DisputeInvoiceRequest(
        @NotBlank(message = "Dispute reason is required")
        String reason
    ) {
    }

    public record InvoiceLineItemResponse(
        LineItemCategory category,
        String description,
        BigDecimal quantity,
        BigDecimal amountUsd
    ) {
        public static InvoiceLineItemResponse from(InvoiceLineItem item) {
            return new InvoiceLineItemResponse(
                item.getCategory(),
                item.getDescription(),
                item.getQuantity(),
                item.getAmount().amount());
        }
    }

    public record InvoiceResponse(
        UUID id,
        String invoiceNumber,
        UUID tripId,
        String contractNumber,
        String vin,
        InvoiceStatus status,
        List<InvoiceLineItemResponse> lineItems,
        BigDecimal grossSubtotalUsd,
        BigDecimal discountAmountUsd,
        BigDecimal totalAmountUsd,
        String paymentReference,
        String disputeReason,
        Instant createdAt,
        Instant issuedAt,
        Instant paidAt
    ) {
        public static InvoiceResponse from(Invoice invoice) {
            return new InvoiceResponse(
                invoice.getId(),
                invoice.getInvoiceNumber(),
                invoice.getTripId(),
                invoice.getContractNumber(),
                invoice.getVin().value(),
                invoice.getStatus(),
                invoice.getLineItems().stream().map(InvoiceLineItemResponse::from).toList(),
                invoice.getGrossSubtotal().amount(),
                invoice.getDiscountAmount().amount(),
                invoice.getTotalAmount().amount(),
                invoice.getPaymentReference(),
                invoice.getDisputeReason(),
                invoice.getCreatedAt(),
                invoice.getIssuedAt(),
                invoice.getPaidAt());
        }
    }
}
