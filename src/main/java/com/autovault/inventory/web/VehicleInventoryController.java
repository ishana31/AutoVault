package com.autovault.inventory.web;

import com.autovault.inventory.api.dto.RegisterVehicleRequest;
import com.autovault.inventory.api.dto.TransitionVehicleStateRequest;
import com.autovault.inventory.api.dto.VehicleResponse;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.inventory.domain.VehicleLifecycleState;
import com.autovault.inventory.service.VehicleInventoryService;
import com.autovault.shared.domain.Vin;
import jakarta.validation.Valid;
import java.util.List;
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
@RequestMapping("/api/v1/vehicles")
public class VehicleInventoryController {

    private final VehicleInventoryService inventoryService;

    public VehicleInventoryController(VehicleInventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public VehicleResponse registerVehicle(@Valid @RequestBody RegisterVehicleRequest request) {
        return VehicleResponse.from(inventoryService.registerVehicle(request));
    }

    @GetMapping
    public List<VehicleResponse> listVehicles(
            @RequestParam(required = false) VehicleClass vehicleClass,
            @RequestParam(required = false) VehicleLifecycleState status) {
        return inventoryService.listVehicles(vehicleClass, status).stream()
            .map(VehicleResponse::from)
            .toList();
    }

    @GetMapping("/{vin}")
    public VehicleResponse getVehicle(@PathVariable String vin) {
        return VehicleResponse.from(inventoryService.getByVin(Vin.of(vin)));
    }

    @PostMapping("/{vin}/activate")
    public VehicleResponse activateVehicle(@PathVariable String vin) {
        return VehicleResponse.from(inventoryService.activateVehicle(Vin.of(vin)));
    }

    @PostMapping("/{vin}/transitions")
    public VehicleResponse transitionState(
            @PathVariable String vin,
            @Valid @RequestBody TransitionVehicleStateRequest request) {
        return VehicleResponse.from(
            inventoryService.transitionState(Vin.of(vin), request.targetState(), request.reason()));
    }
}
