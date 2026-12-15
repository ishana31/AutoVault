package com.autovault.inventory.repository;

import com.autovault.inventory.domain.Vehicle;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.inventory.domain.VehicleLifecycleState;
import com.autovault.shared.domain.Vin;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VehicleRepository extends JpaRepository<Vehicle, UUID> {

    Optional<Vehicle> findByVin(Vin vin);

    boolean existsByVin(Vin vin);

    List<Vehicle> findByStatus(VehicleLifecycleState status);

    List<Vehicle> findByVehicleClassAndStatus(VehicleClass vehicleClass, VehicleLifecycleState status);

    List<Vehicle> findByModelIgnoreCase(String model);
}
