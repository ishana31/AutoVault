package com.autovault.dispatch.web;

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.autovault.contracts.api.dto.ContractDtos.CreateContractRequest;
import com.autovault.contracts.domain.SlaTier;
import com.autovault.contracts.service.ContractService;
import com.autovault.dispatch.api.dto.DispatchDtos.CreateReservationRequest;
import com.autovault.dispatch.domain.TripReservation;
import com.autovault.dispatch.service.DispatchService;
import com.autovault.inventory.api.dto.RegisterVehicleRequest;
import com.autovault.inventory.domain.VehicleClass;
import com.autovault.inventory.service.VehicleInventoryService;
import com.autovault.shared.domain.Vin;
import com.autovault.telemetry.api.dto.IngestTelemetryRequest;
import com.autovault.telemetry.service.TelemetryIngestionService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class DispatchSwapAndAnalyticsControllerTest {

    private static final String VIN_1 = "5YJ3E1EA1KF317201";
    private static final String VIN_2 = "5YJ3E1EA3KF317202";
    private static final String VIN_3 = "5YJ3E1EA5KF317203";
    private static final String VIN_4 = "5YJ3E1EA7KF317204";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ContractService contractService;

    @Autowired
    private VehicleInventoryService inventoryService;

    @Autowired
    private TelemetryIngestionService telemetryService;

    @Autowired
    private DispatchService dispatchService;

    @Test
    void executesSwapEndpointsEnforcesHttp422OnThirdSwapAndReturnsAnalyticsReadiness() throws Exception {
        setupFleet();
        TripReservation reservation = dispatchService.reserveTrip(new CreateReservationRequest(
            "CTR-MVC-PRI-01",
            VIN_1,
            "DRV-MVC-1",
            Instant.parse("2026-08-01T08:00:00Z"),
            Instant.parse("2026-08-01T14:00:00Z"),
            new BigDecimal("150.00")));

        // Non-dispatched reservation swap -> 422 Unprocessable Entity
        mockMvc.perform(post("/api/v1/dispatch/reservations/{id}/swap-vehicle", reservation.getId())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "incidentReason": "MECHANICAL_FAULT",
                      "outgoingIncidentOdometerKm": 1020.00
                    }
                    """))
            .andExpect(status().isUnprocessableEntity());

        // Dispatch trip
        dispatchService.dispatchTrip(reservation.getId(), Instant.parse("2026-08-01T08:00:00Z"));

        // GET swap-candidates -> 200 OK ordered by 4-key comparator (exact class VIN_2 before upgrade VIN_3/VIN_4)
        mockMvc.perform(get("/api/v1/dispatch/reservations/{id}/swap-candidates", reservation.getId())
                .param("currentOdometerKm", "1040.00"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$", hasSize(3)))
            .andExpect(jsonPath("$[0].vin", is(VIN_2)))
            .andExpect(jsonPath("$[0].classTierDelta", is(0)))
            .andExpect(jsonPath("$[0].slaUpgradeRequired", is(false)))
            .andExpect(jsonPath("$[1].vin", is(VIN_3)))
            .andExpect(jsonPath("$[1].slaUpgradeRequired", is(true)));

        // POST 1st swap -> 201 Created
        mockMvc.perform(post("/api/v1/dispatch/reservations/{id}/swap-vehicle", reservation.getId())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "incidentReason": "MECHANICAL_FAULT",
                      "outgoingIncidentOdometerKm": 1040.00,
                      "notes": "Motor inverter fault",
                      "swappedAt": "2026-08-01T09:00:00Z"
                    }
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.swapSequence", is(1)))
            .andExpect(jsonPath("$.outgoingVin", is(VIN_1)))
            .andExpect(jsonPath("$.incomingVin", is(VIN_2)))
            .andExpect(jsonPath("$.legDrivenKm", is(40.0)))
            .andExpect(jsonPath("$.slaUpgradeApplied", is(false)))
            .andExpect(jsonPath("$.workOrderId", notNullValue()));

        // POST 2nd swap -> 201 Created (auto-upgrades to VIN_3 SUV)
        mockMvc.perform(post("/api/v1/dispatch/reservations/{id}/swap-vehicle", reservation.getId())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "incidentReason": "THERMAL_ALERT",
                      "outgoingIncidentOdometerKm": 2050.00,
                      "notes": "Cell temperature spike",
                      "swappedAt": "2026-08-01T10:30:00Z"
                    }
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.swapSequence", is(2)))
            .andExpect(jsonPath("$.outgoingVin", is(VIN_2)))
            .andExpect(jsonPath("$.incomingVin", is(VIN_3)))
            .andExpect(jsonPath("$.slaUpgradeApplied", is(true)));

        // POST 3rd swap -> 422 Unprocessable Entity (max 2 swaps enforced)
        mockMvc.perform(post("/api/v1/dispatch/reservations/{id}/swap-vehicle", reservation.getId())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "incidentReason": "BATTERY_DEPLETION",
                      "outgoingIncidentOdometerKm": 3020.00,
                      "swappedAt": "2026-08-01T11:30:00Z"
                    }
                    """))
            .andExpect(status().isUnprocessableEntity())
            .andExpect(jsonPath("$.status", is(422)));

        // GET swaps history -> 200 OK with 2 ordered records
        mockMvc.perform(get("/api/v1/dispatch/reservations/{id}/swaps", reservation.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$", hasSize(2)))
            .andExpect(jsonPath("$[0].swapSequence", is(1)))
            .andExpect(jsonPath("$[1].swapSequence", is(2)));

        // GET fleet readiness analytics -> 200 OK reflecting holds, active trip, swaps, and class breakdown
        mockMvc.perform(get("/api/v1/fleet/analytics/readiness"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalVehicles", greaterThanOrEqualTo(4)))
            .andExpect(jsonPath("$.vehiclesOnMaintenanceHold", greaterThanOrEqualTo(2)))
            .andExpect(jsonPath("$.activeTripsCount", greaterThanOrEqualTo(1)))
            .andExpect(jsonPath("$.totalEmergencySwapsRecorded", greaterThanOrEqualTo(2)))
            .andExpect(jsonPath("$.classBreakdown", notNullValue()));
    }

    @Test
    void returnsHttp404ForUnknownReservationAndHttp409ForOverlappingReservationConflict() throws Exception {
        setupFleet();
        UUID unknownId = UUID.randomUUID();

        mockMvc.perform(get("/api/v1/dispatch/reservations/{id}/swaps", unknownId))
            .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/dispatch/reservations/{id}/swap-vehicle", unknownId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "incidentReason": "MECHANICAL_FAULT",
                      "outgoingIncidentOdometerKm": 1050.00
                    }
                    """))
            .andExpect(status().isNotFound());

        // Create valid reservation then attempt overlapping reservation on same VIN -> 409 Conflict
        dispatchService.reserveTrip(new CreateReservationRequest(
            "CTR-MVC-PRI-01",
            VIN_1,
            "DRV-CONFLICT-1",
            Instant.parse("2026-08-02T08:00:00Z"),
            Instant.parse("2026-08-02T12:00:00Z"),
            new BigDecimal("100.00")));

        mockMvc.perform(post("/api/v1/dispatch/reservations")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "contractNumber": "CTR-MVC-PRI-01",
                      "vin": "%s",
                      "driverId": "DRV-CONFLICT-2",
                      "plannedStart": "2026-08-02T10:00:00Z",
                      "plannedEnd": "2026-08-02T14:00:00Z",
                      "plannedDistanceKm": 90.00
                    }
                    """.formatted(VIN_1)))
            .andExpect(status().isConflict());
    }

    private void setupFleet() {
        contractService.createContract(new CreateContractRequest(
            "CTR-MVC-PRI-01",
            "CUST-MVC-01",
            "MockMvc Logistics",
            SlaTier.PRIORITY,
            Set.of(VehicleClass.COMPACT),
            Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-12-31T23:59:59Z"),
            new BigDecimal("180.00"),
            new BigDecimal("25.00"),
            new BigDecimal("200.00"),
            new BigDecimal("0.45"),
            new BigDecimal("0.32")));

        registerVehicle(VIN_1, "Bolt EV 1", VehicleClass.COMPACT, "65.00", "5.00", "1000.00", "90.0");
        registerVehicle(VIN_2, "Bolt EV 2", VehicleClass.COMPACT, "65.00", "5.00", "2000.00", "88.0");
        registerVehicle(VIN_3, "Model Y", VehicleClass.SUV, "80.00", "4.50", "3000.00", "95.0");
        registerVehicle(VIN_4, "Rivian EDV", VehicleClass.CARGO_VAN, "100.00", "3.80", "4000.00", "92.0");
    }

    private void registerVehicle(
            String vin,
            String model,
            VehicleClass vehicleClass,
            String batteryKwh,
            String efficiency,
            String odometerKm,
            String socPercent) {
        inventoryService.registerVehicle(new RegisterVehicleRequest(
            vin,
            model,
            vehicleClass,
            new BigDecimal(batteryKwh),
            new BigDecimal(efficiency),
            new BigDecimal(odometerKm)));
        inventoryService.activateVehicle(Vin.of(vin));
        telemetryService.ingestHeartbeat(new IngestTelemetryRequest(
            vin,
            new BigDecimal(odometerKm),
            new BigDecimal(socPercent),
            new BigDecimal("24.0"),
            Set.of(),
            Instant.parse("2026-08-01T07:00:00Z")));
    }
}
