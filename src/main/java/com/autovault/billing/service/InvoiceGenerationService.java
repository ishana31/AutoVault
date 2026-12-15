package com.autovault.billing.service;

import com.autovault.billing.domain.Invoice;
import com.autovault.billing.domain.InvoiceLineItem;
import com.autovault.billing.domain.LineItemCategory;
import com.autovault.billing.repository.InvoiceRepository;
import com.autovault.charging.domain.ChargingSession;
import com.autovault.charging.service.ChargingSessionService;
import com.autovault.contracts.domain.FleetContract;
import com.autovault.contracts.service.ContractService;
import com.autovault.dispatch.domain.TripReservation;
import com.autovault.dispatch.domain.TripStatus;
import com.autovault.dispatch.service.DispatchService;
import com.autovault.maintenance.service.MaintenanceService;
import com.autovault.shared.domain.Money;
import com.autovault.shared.exception.DomainRuleViolationException;
import com.autovault.shared.exception.ResourceConflictException;
import com.autovault.shared.exception.ResourceNotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InvoiceGenerationService {

    private final InvoiceRepository invoiceRepository;
    private final DispatchService dispatchService;
    private final ContractService contractService;
    private final ChargingSessionService chargingService;
    private final MaintenanceService maintenanceService;
    private final Money lateReturnFeePerMinute;
    private final AtomicLong sequence = new AtomicLong(1000L);

    public InvoiceGenerationService(
            InvoiceRepository invoiceRepository,
            DispatchService dispatchService,
            ContractService contractService,
            ChargingSessionService chargingService,
            MaintenanceService maintenanceService,
            @Value("${autovault.billing.late-return-fee-per-minute-usd:0.75}")
            BigDecimal lateReturnFeePerMinuteUsd) {
        this.invoiceRepository = invoiceRepository;
        this.dispatchService = dispatchService;
        this.contractService = contractService;
        this.chargingService = chargingService;
        this.maintenanceService = maintenanceService;
        this.lateReturnFeePerMinute = Money.usd(lateReturnFeePerMinuteUsd);
    }

    @Transactional
    public Invoice generateInvoiceForTrip(UUID tripId) {
        if (invoiceRepository.existsByTripId(tripId)) {
            throw new ResourceConflictException("Invoice already exists for trip " + tripId);
        }

        TripReservation trip = dispatchService.getReservation(tripId);
        if (trip.getStatus() != TripStatus.COMPLETED) {
            throw new DomainRuleViolationException(
                "Cannot generate invoice for trip %s in non-completed state %s"
                    .formatted(tripId, trip.getStatus()));
        }

        FleetContract contract = contractService.getByContractNumber(trip.getContractNumber());
        List<InvoiceLineItem> items = new ArrayList<>();
        Money grossSubtotal = Money.zeroUsd();

        // 1. Duration base charge
        long billableHours = trip.effectiveBillableHoursCeiling();
        Money baseCharge = contract.calculateDurationBaseCharge(billableHours);
        items.add(new InvoiceLineItem(
            LineItemCategory.BASE_DURATION,
            "Base fleet rental (%d billable ceiling hours)".formatted(billableHours),
            BigDecimal.valueOf(billableHours),
            baseCharge));
        grossSubtotal = grossSubtotal.add(baseCharge);

        // 2. Mileage overage charge
        BigDecimal drivenKm = trip.getActualDrivenKm();
        Money mileageOverage = contract.calculateMileageOverageCharge(drivenKm);
        if (mileageOverage.isPositive()) {
            BigDecimal excessKm = drivenKm.subtract(contract.getIncludedKmAllowance());
            items.add(new InvoiceLineItem(
                LineItemCategory.MILEAGE_OVERAGE,
                "Excess mileage above %s km allowance".formatted(contract.getIncludedKmAllowance()),
                excessKm,
                mileageOverage));
            grossSubtotal = grossSubtotal.add(mileageOverage);
        }

        // 3. SLA tier service assurance fee
        Money slaFee = contract.getSlaTier().perTripSlaFee();
        if (slaFee.isPositive()) {
            items.add(new InvoiceLineItem(
                LineItemCategory.SLA_FEE,
                "%s SLA tier assurance fee".formatted(contract.getSlaTier().name()),
                BigDecimal.ONE,
                slaFee));
            grossSubtotal = grossSubtotal.add(slaFee);
        }

        // 4. Charging energy & billable post-charge idle fees
        List<ChargingSession> sessions = chargingService.findCompletedSessionsForTrip(tripId);
        BigDecimal totalEnergyKwh = sessions.stream()
            .map(ChargingSession::getEnergyDeliveredKwh)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (totalEnergyKwh.compareTo(BigDecimal.ZERO) > 0) {
            Money energyCharge = contract.getChargingPerKwhRate().multiply(totalEnergyKwh);
            items.add(new InvoiceLineItem(
                LineItemCategory.CHARGING_ENERGY,
                "Depot EV charging energy (%s kWh)".formatted(totalEnergyKwh),
                totalEnergyKwh,
                energyCharge));
            grossSubtotal = grossSubtotal.add(energyCharge);
        }

        long totalBillableIdleMinutes = sessions.stream()
            .mapToLong(ChargingSession::getBillableIdleMinutes)
            .sum();
        if (totalBillableIdleMinutes > 0L) {
            Money idleCharge = chargingService.getIdleFeePerMinute().multiply(totalBillableIdleMinutes);
            items.add(new InvoiceLineItem(
                LineItemCategory.CHARGING_IDLE_FEE,
                "Post-charge stall idle fee (%d billable min beyond %d min grace)"
                    .formatted(totalBillableIdleMinutes, chargingService.getIdleGraceMinutes()),
                BigDecimal.valueOf(totalBillableIdleMinutes),
                idleCharge));
            grossSubtotal = grossSubtotal.add(idleCharge);
        }

        // 5. Late return penalty
        long lateMinutes = trip.getLateReturnMinutes();
        if (lateMinutes > 0L) {
            Money latePenalty = lateReturnFeePerMinute.multiply(lateMinutes);
            items.add(new InvoiceLineItem(
                LineItemCategory.LATE_RETURN_PENALTY,
                "Late vehicle return penalty (%d min)".formatted(lateMinutes),
                BigDecimal.valueOf(lateMinutes),
                latePenalty));
            grossSubtotal = grossSubtotal.add(latePenalty);
        }

        // 6. Post-trip maintenance inspection / damage charges
        Money damageCharges = maintenanceService.calculateTripInspectionAndDamageCharges(tripId);
        if (damageCharges.isPositive()) {
            items.add(new InvoiceLineItem(
                LineItemCategory.MAINTENANCE_DAMAGE,
                "Post-trip inspection and damage remediation",
                BigDecimal.ONE,
                damageCharges));
            grossSubtotal = grossSubtotal.add(damageCharges);
        }

        // 7. SLA tier loyalty discount applied to rental base + mileage overage
        BigDecimal discountPct = contract.getSlaTier().tierDiscountPercent();
        Money discountableBase = baseCharge.add(mileageOverage);
        Money discountAmount = discountableBase.percentage(discountPct);
        if (discountAmount.isPositive()) {
            items.add(new InvoiceLineItem(
                LineItemCategory.TIER_DISCOUNT,
                "%s tier discount (%s%% on rental & mileage)"
                    .formatted(contract.getSlaTier().name(), discountPct),
                discountPct,
                discountAmount.multiply(BigDecimal.valueOf(-1))));
        }

        Money totalAmount = grossSubtotal.subtract(discountAmount).maxZero();
        String invoiceNumber = "INV-" + sequence.incrementAndGet() + "-"
            + tripId.toString().substring(0, 6).toUpperCase();

        Invoice invoice = new Invoice(
            invoiceNumber,
            tripId,
            contract.getContractNumber(),
            trip.getVin(),
            items,
            grossSubtotal,
            discountAmount,
            totalAmount,
            Instant.now());
        return invoiceRepository.save(invoice);
    }

    @Transactional
    public Invoice issueInvoice(UUID invoiceId) {
        Invoice invoice = getInvoice(invoiceId);
        invoice.issue(Instant.now());
        return invoiceRepository.save(invoice);
    }

    @Transactional
    public Invoice payInvoice(UUID invoiceId, String paymentReference) {
        Invoice invoice = getInvoice(invoiceId);
        invoice.markPaid(paymentReference, Instant.now());
        return invoiceRepository.save(invoice);
    }

    @Transactional
    public Invoice disputeInvoice(UUID invoiceId, String reason) {
        Invoice invoice = getInvoice(invoiceId);
        invoice.raiseDispute(reason);
        return invoiceRepository.save(invoice);
    }

    @Transactional(readOnly = true)
    public Invoice getInvoice(UUID invoiceId) {
        return invoiceRepository.findById(invoiceId)
            .orElseThrow(() -> new ResourceNotFoundException("Invoice", invoiceId));
    }

    @Transactional(readOnly = true)
    public List<Invoice> listByContract(String contractNumber) {
        return invoiceRepository.findByContractNumberIgnoreCaseOrderByCreatedAtDesc(contractNumber.trim());
    }
}
