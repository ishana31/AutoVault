package com.autovault.inventory.service;

import com.autovault.inventory.api.dto.RegisterVehicleRequest;
import com.autovault.inventory.domain.Vehicle;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.inventory.domain.VehicleLifecycleState;
import com.autovault.inventory.repository.VehicleRepository;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.ResourceConflictException;
import com.autovault.shared.exception.ResourceNotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VehicleInventoryService {

    private final VehicleRepository vehicleRepository;

    public VehicleInventoryService(VehicleRepository vehicleRepository) {
        this.vehicleRepository = vehicleRepository;
    }

    @Transactional
    public Vehicle registerVehicle(RegisterVehicleRequest request) {
        Vin vin = Vin.of(request.vin());
        if (vehicleRepository.existsByVin(vin)) {
            throw new ResourceConflictException("Vehicle with VIN " + vin + " is already registered");
        }
        Vehicle vehicle = new Vehicle(
            vin,
            request.model(),
            request.vehicleClass(),
            request.batteryCapacityKwh(),
            request.efficiencyKmPerKwh(),
            request.initialOdometerKm(),
            Instant.now());
        return vehicleRepository.save(vehicle);
    }

    @Transactional(readOnly = true)
    public Vehicle getByVin(Vin vin) {
        return vehicleRepository.findByVin(vin)
            .orElseThrow(() -> new ResourceNotFoundException("Vehicle", vin.value()));
    }

    @Transactional(readOnly = true)
    public List<Vehicle> listVehicles(VehicleClass vehicleClass, VehicleLifecycleState status) {
        if (vehicleClass != null && status != null) {
            return vehicleRepository.findByVehicleClassAndStatus(vehicleClass, status);
        }
        if (status != null) {
            return vehicleRepository.findByStatus(status);
        }
        if (vehicleClass != null) {
            return vehicleRepository.findAll().stream()
                .filter(v -> v.getVehicleClass() == vehicleClass)
                .toList();
        }
        return vehicleRepository.findAll();
    }

    @Transactional(readOnly = true)
    public List<Vehicle> findByModel(String model) {
        return vehicleRepository.findByModelIgnoreCase(model);
    }

    @Transactional
    public Vehicle activateVehicle(Vin vin) {
        Vehicle vehicle = getByVin(vin);
        vehicle.transitionTo(VehicleLifecycleState.AVAILABLE);
        return vehicleRepository.save(vehicle);
    }

    @Transactional
    public Vehicle transitionState(Vin vin, VehicleLifecycleState targetState, String reason) {
        Vehicle vehicle = getByVin(vin);
        if (targetState == VehicleLifecycleState.MAINTENANCE_HOLD) {
            vehicle.placeOnMaintenanceHold(reason);
        } else {
            vehicle.transitionTo(targetState);
        }
        return vehicleRepository.save(vehicle);
    }

    @Transactional
    public Vehicle placeOnMaintenanceHold(Vin vin, String reason) {
        Vehicle vehicle = getByVin(vin);
        vehicle.placeOnMaintenanceHold(reason);
        return vehicleRepository.save(vehicle);
    }

    @Transactional
    public Vehicle releaseMaintenanceHoldIfHeld(Vin vin) {
        Vehicle vehicle = getByVin(vin);
        if (vehicle.getStatus() == VehicleLifecycleState.MAINTENANCE_HOLD) {
            vehicle.releaseMaintenanceHold();
            return vehicleRepository.save(vehicle);
        }
        return vehicle;
    }

    @Transactional
    public Vehicle synchronizeOdometer(Vin vin, BigDecimal odometerKm) {
        Vehicle vehicle = getByVin(vin);
        vehicle.recordOdometerReading(odometerKm);
        return vehicleRepository.save(vehicle);
    }
}
