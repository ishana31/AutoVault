package com.autovault.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autovault.charging.api.dto.ChargingDtos.CompleteChargingSessionRequest;
import com.autovault.charging.api.dto.ChargingDtos.CreateDepotRequest;
import com.autovault.charging.api.dto.ChargingDtos.CreateStallRequest;
import com.autovault.charging.api.dto.ChargingDtos.PlugInSessionRequest;
import com.autovault.charging.domain.ChargingSession;
import com.autovault.charging.service.ChargingSessionService;
import com.autovault.inventory.api.dto.RegisterVehicleRequest;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.inventory.domain.VehicleLifecycleState;
import com.autovault.inventory.service.VehicleInventoryService;
import com.autovault.shared.domain.Vin;
import com.autovault.shared.exception.ResourceConflictException;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class ChargingSessionIntegrationTest {

    private static final String VIN_A = "5YJ3E1EA2KF317000";
    private static final String VIN_B = "11111111111111111";

    @Autowired
    private VehicleInventoryService inventoryService;

    @Autowired
    private ChargingSessionService chargingService;

    @Test
    void dynamicallyRebalancesDepotLoadOnConcurrentSessionsAndComputesPostChargeIdleMinutes() {
        registerActiveVehicle(VIN_A);
        registerActiveVehicle(VIN_B);

        chargingService.registerDepot(
            new CreateDepotRequest("SFO-DEPOT-1", "San Francisco South Depot", new BigDecimal("200.00")));
        chargingService.registerStall("SFO-DEPOT-1", new CreateStallRequest("STALL-01", new BigDecimal("150.00")));
        chargingService.registerStall("SFO-DEPOT-1", new CreateStallRequest("STALL-02", new BigDecimal("150.00")));

        Instant plugInTime = Instant.parse("2026-06-15T18:00:00Z");
        ChargingSession s1 = chargingService.plugInVehicle(
            new PlugInSessionRequest("SFO-DEPOT-1", "STALL-01", VIN_A, new BigDecimal("150.00"), null, plugInTime));
        s1 = chargingService.startCharging(s1.getId());

        assertThat(s1.getAllocatedKw()).isEqualByComparingTo("150.00");
        assertThat(inventoryService.getByVin(Vin.of(VIN_A)).getStatus()).isEqualTo(VehicleLifecycleState.CHARGING);

        // Cannot plug a second vehicle into the same occupied stall
        assertThatThrownBy(() -> chargingService.plugInVehicle(
                new PlugInSessionRequest("SFO-DEPOT-1", "STALL-01", VIN_B, new BigDecimal("120.00"), null, plugInTime)))
            .isInstanceOf(ResourceConflictException.class);

        // Second stall starts charging -> 300 kW total demand curtailed proportionally to 100 kW + 100 kW
        ChargingSession s2 = chargingService.plugInVehicle(
            new PlugInSessionRequest("SFO-DEPOT-1", "STALL-02", VIN_B, new BigDecimal("150.00"), null, plugInTime));
        s2 = chargingService.startCharging(s2.getId());

        assertThat(chargingService.getSession(s1.getId()).getAllocatedKw()).isEqualByComparingTo("100.00");
        assertThat(s2.getAllocatedKw()).isEqualByComparingTo("100.00");

        // Complete s1 with 35 idle minutes (grace = 15 -> 20 billable idle minutes); s2 rebounds to 150 kW!
        ChargingSession completedS1 = chargingService.completeSession(
            s1.getId(),
            new CompleteChargingSessionRequest(
                new BigDecimal("52.40"),
                Instant.parse("2026-06-15T18:40:00Z"),
                Instant.parse("2026-06-15T19:15:00Z")));

        assertThat(completedS1.getTotalIdleMinutes()).isEqualTo(35L);
        assertThat(completedS1.getBillableIdleMinutes()).isEqualTo(20L);
        assertThat(inventoryService.getByVin(Vin.of(VIN_A)).getStatus()).isEqualTo(VehicleLifecycleState.AVAILABLE);
        assertThat(chargingService.getSession(s2.getId()).getAllocatedKw()).isEqualByComparingTo("150.00");
    }

    private void registerActiveVehicle(String vin) {
        inventoryService.registerVehicle(new RegisterVehicleRequest(
            vin,
            "Rivian EDV 700",
            VehicleClass.CARGO_VAN,
            new BigDecimal("100.00"),
            new BigDecimal("3.50"),
            new BigDecimal("250.00")));
        inventoryService.activateVehicle(Vin.of(vin));
    }
}
