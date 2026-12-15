package com.autovault.contracts.service;

import com.autovault.contracts.api.dto.ContractDtos.CreateContractRequest;
import com.autovault.contracts.domain.FleetContract;
import com.autovault.contracts.repository.FleetContractRepository;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.shared.domain.Money;
import com.autovault.shared.domain.TimeWindow;
import com.autovault.shared.exception.ResourceConflictException;
import com.autovault.shared.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ContractService {

    private final FleetContractRepository contractRepository;

    public ContractService(FleetContractRepository contractRepository) {
        this.contractRepository = contractRepository;
    }

    @Transactional
    public FleetContract createContract(CreateContractRequest request) {
        if (contractRepository.existsByContractNumberIgnoreCase(request.contractNumber().trim())) {
            throw new ResourceConflictException("Contract already exists: " + request.contractNumber());
        }
        FleetContract contract = new FleetContract(
            request.contractNumber(),
            request.customerAccountCode(),
            request.companyName(),
            request.slaTier(),
            request.allowedVehicleClasses(),
            TimeWindow.between(request.validFrom(), request.validUntil()),
            Money.usd(request.dailyBaseRateUsd()),
            Money.usd(request.hourlyBaseRateUsd()),
            request.includedKmAllowance(),
            Money.usd(request.overagePerKmRateUsd()),
            Money.usd(request.chargingPerKwhRateUsd()));
        return contractRepository.save(contract);
    }

    @Transactional(readOnly = true)
    public FleetContract getByContractNumber(String contractNumber) {
        return contractRepository.findByContractNumberIgnoreCase(contractNumber.trim())
            .orElseThrow(() -> new ResourceNotFoundException("FleetContract", contractNumber));
    }

    @Transactional(readOnly = true)
    public FleetContract validateContractEligibility(
            String contractNumber, VehicleClass vehicleClass, TimeWindow reservationWindow) {
        FleetContract contract = getByContractNumber(contractNumber);
        contract.assertCoversTrip(vehicleClass, reservationWindow);
        return contract;
    }

    @Transactional
    public FleetContract suspendContract(String contractNumber) {
        FleetContract contract = getByContractNumber(contractNumber);
        contract.suspend();
        return contractRepository.save(contract);
    }
}
