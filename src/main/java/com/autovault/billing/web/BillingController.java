package com.autovault.billing.web;

import com.autovault.billing.api.dto.BillingDtos.DisputeInvoiceRequest;
import com.autovault.billing.api.dto.BillingDtos.InvoiceResponse;
import com.autovault.billing.api.dto.BillingDtos.PayInvoiceRequest;
import com.autovault.billing.service.InvoiceGenerationService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/billing/invoices")
public class BillingController {

    private final InvoiceGenerationService invoiceService;

    public BillingController(InvoiceGenerationService invoiceService) {
        this.invoiceService = invoiceService;
    }

    @PostMapping("/trips/{tripId}")
    @ResponseStatus(HttpStatus.CREATED)
    public InvoiceResponse generateTripInvoice(@PathVariable UUID tripId) {
        return InvoiceResponse.from(invoiceService.generateInvoiceForTrip(tripId));
    }

    @GetMapping("/{invoiceId}")
    public InvoiceResponse getInvoice(@PathVariable UUID invoiceId) {
        return InvoiceResponse.from(invoiceService.getInvoice(invoiceId));
    }

    @GetMapping
    public List<InvoiceResponse> listByContract(@RequestParam String contractNumber) {
        return invoiceService.listByContract(contractNumber).stream()
            .map(InvoiceResponse::from)
            .toList();
    }

    @PostMapping("/{invoiceId}/issue")
    public InvoiceResponse issueInvoice(@PathVariable UUID invoiceId) {
        return InvoiceResponse.from(invoiceService.issueInvoice(invoiceId));
    }

    @PostMapping("/{invoiceId}/pay")
    public InvoiceResponse payInvoice(
            @PathVariable UUID invoiceId,
            @Valid @RequestBody PayInvoiceRequest request) {
        return InvoiceResponse.from(invoiceService.payInvoice(invoiceId, request.paymentReference()));
    }

    @PostMapping("/{invoiceId}/dispute")
    public InvoiceResponse disputeInvoice(
            @PathVariable UUID invoiceId,
            @Valid @RequestBody DisputeInvoiceRequest request) {
        return InvoiceResponse.from(invoiceService.disputeInvoice(invoiceId, request.reason()));
    }
}
