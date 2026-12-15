package com.autovault.contracts.web;

import com.autovault.contracts.api.dto.ContractDtos.ContractResponse;
import com.autovault.contracts.api.dto.ContractDtos.CreateContractRequest;
import com.autovault.contracts.service.ContractService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/contracts")
public class ContractController {

    private final ContractService contractService;

    public ContractController(ContractService contractService) {
        this.contractService = contractService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ContractResponse createContract(@Valid @RequestBody CreateContractRequest request) {
        return ContractResponse.from(contractService.createContract(request));
    }

    @GetMapping("/{contractNumber}")
    public ContractResponse getContract(@PathVariable String contractNumber) {
        return ContractResponse.from(contractService.getByContractNumber(contractNumber));
    }

    @PostMapping("/{contractNumber}/suspend")
    public ContractResponse suspendContract(@PathVariable String contractNumber) {
        return ContractResponse.from(contractService.suspendContract(contractNumber));
    }
}
