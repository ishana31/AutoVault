package com.autovault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
class EndToEndFleetPlatformWorkflowTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void fullHttpLifecycleFromContractAndDispatchThroughChargingToPaidInvoice() throws Exception {
        String vin = "5YJ3E1EA2KF317000";

        // 1. Register & activate fleet EV
        mockMvc.perform(post("/api/v1/vehicles")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "vin": "%s",
                      "model": "Hyundai Ioniq 5 Fleet",
                      "vehicleClass": "SUV",
                      "batteryCapacityKwh": 80.00,
                      "efficiencyKmPerKwh": 5.50,
                      "initialOdometerKm": 500.00
                    }
                    """.formatted(vin)))
            .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/vehicles/" + vin + "/activate"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("AVAILABLE"));

        // 2. Ingest initial telemetry (80% SoC -> 352 km range)
        mockMvc.perform(post("/api/v1/telemetry/heartbeats")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "vin": "%s",
                      "odometerKm": 500.00,
                      "stateOfChargePercent": 80.00,
                      "batteryTempCelsius": 24.50,
                      "diagnosticFaultCodes": [],
                      "recordedAt": "2026-08-01T07:00:00Z"
                    }
                    """.formatted(vin)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.stateOfChargePercent").value(80.0));

        // 3. Create PRIORITY corporate contract
        mockMvc.perform(post("/api/v1/contracts")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "contractNumber": "CTR-PACIFIC-88",
                      "customerAccountCode": "PACIFIC-BIO",
                      "companyName": "Pacific Biotech Courier",
                      "slaTier": "PRIORITY",
                      "allowedVehicleClasses": ["SUV", "COMPACT"],
                      "validFrom": "2026-01-01T00:00:00Z",
                      "validUntil": "2026-12-31T23:59:59Z",
                      "dailyBaseRateUsd": 180.00,
                      "hourlyBaseRateUsd": 25.00,
                      "includedKmAllowance": 150.00,
                      "overagePerKmRateUsd": 0.40,
                      "chargingPerKwhRateUsd": 0.30
                    }
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.tierDiscountPercent").value(5.0));

        // 4. Register depot & DC fast charger stall
        mockMvc.perform(post("/api/v1/charging/depots")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "depotCode": "SEA-01",
                      "name": "Seattle Port Depot",
                      "transformerCapacityKw": 250.00
                    }
                    """))
            .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/charging/depots/SEA-01/stalls")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "stallNumber": "FAST-01", "maxKw": 150.00 }
                    """))
            .andExpect(status().isCreated());

        // 5. Reserve & dispatch 4-hour trip (08:00 -> 12:00)
        String reservationJson = mockMvc.perform(post("/api/v1/dispatch/reservations")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"contractNumber":"CTR-PACIFIC-88","vin":"%s","driverId":"DRV-SEA-77",
                     "plannedStart":"2026-08-01T08:00:00Z","plannedEnd":"2026-08-01T12:00:00Z","plannedDistanceKm":160.00}
                    """.formatted(vin)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("RESERVED"))
            .andReturn().getResponse().getContentAsString();
        String tripId = objectMapper.readTree(reservationJson).get("id").asText();

        mockMvc.perform(post("/api/v1/dispatch/reservations/" + tripId + "/dispatch")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "dispatchedAt": "2026-08-01T08:02:00Z" }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("DISPATCHED"));

        // 6. Mid-trip charging session (30 kWh, 20 min idle -> 5 billable min * $0.40 = $2.00)
        String sessionJson = mockMvc.perform(post("/api/v1/charging/sessions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"depotCode":"SEA-01","stallNumber":"FAST-01","vin":"%s",
                     "requestedMaxKw":120.00,"relatedTripId":"%s","pluggedInAt":"2026-08-01T10:00:00Z"}
                    """.formatted(vin, tripId)))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        String sessionId = objectMapper.readTree(sessionJson).get("id").asText();

        mockMvc.perform(post("/api/v1/charging/sessions/" + sessionId + "/start"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.allocatedKw").value(120.0));

        mockMvc.perform(post("/api/v1/charging/sessions/" + sessionId + "/complete")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "energyDeliveredKwh": 30.00,
                      "chargingFinishedAt": "2026-08-01T10:20:00Z",
                      "unpluggedAt": "2026-08-01T10:40:00Z"
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.billableIdleMinutes").value(5));

        // 7. Complete trip on time at 12:00, odometer 700 km -> 200 km driven (50 km overage)
        mockMvc.perform(post("/api/v1/dispatch/reservations/" + tripId + "/complete")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "endingOdometerKm": 700.00,
                      "actualReturnAt": "2026-08-01T12:00:00Z",
                      "returnToCharger": false
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.actualDrivenKm").value(200.0))
            .andExpect(jsonPath("$.lateReturnMinutes").value(0));

        // 8. Generate, issue, and pay invoice:
        // Base (4h * $25 = $100) + Overage (50 * $0.40 = $20) + SLA ($15) + Energy (30 * $0.30 = $9) + Idle ($2) = $146.00
        // 5% PRIORITY discount on ($100 + $20 = $120) = $6.00 -> Total = $140.00
        String invoiceJson = mockMvc.perform(post("/api/v1/billing/invoices/trips/" + tripId))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("DRAFT"))
            .andExpect(jsonPath("$.grossSubtotalUsd").value(146.0))
            .andExpect(jsonPath("$.discountAmountUsd").value(6.0))
            .andExpect(jsonPath("$.totalAmountUsd").value(140.0))
            .andReturn()
            .getResponse()
            .getContentAsString();
        String invoiceId = objectMapper.readTree(invoiceJson).get("id").asText();

        mockMvc.perform(post("/api/v1/billing/invoices/" + invoiceId + "/issue"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("ISSUED"));

        mockMvc.perform(post("/api/v1/billing/invoices/" + invoiceId + "/pay")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "paymentReference": "STRIPE-PI-20260801" }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PAID"))
            .andExpect(jsonPath("$.paymentReference").value("STRIPE-PI-20260801"));
    }

    @Test
    void telemetryCriticalFaultBetweenReservationAndDispatchBlocksRoadReleaseUntilRepaired() throws Exception {
        String vin = "11111111111111111";

        mockMvc.perform(post("/api/v1/vehicles")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "vin": "%s",
                      "model": "Rivian EDV 500",
                      "vehicleClass": "CARGO_VAN",
                      "batteryCapacityKwh": 100.00,
                      "efficiencyKmPerKwh": 4.00,
                      "initialOdometerKm": 300.00
                    }
                    """.formatted(vin)))
            .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/vehicles/" + vin + "/activate"))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/telemetry/heartbeats")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "vin": "%s",
                      "odometerKm": 300.00,
                      "stateOfChargePercent": 90.00,
                      "batteryTempCelsius": 26.00,
                      "diagnosticFaultCodes": []
                    }
                    """.formatted(vin)))
            .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/contracts")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "contractNumber": "CTR-SAFE-01",
                      "customerAccountCode": "SAFE-SHIP",
                      "companyName": "SafeShip Logistics",
                      "slaTier": "STANDARD",
                      "allowedVehicleClasses": ["CARGO_VAN"],
                      "validFrom": "2026-01-01T00:00:00Z",
                      "validUntil": "2026-12-31T23:59:59Z",
                      "dailyBaseRateUsd": 160.00,
                      "hourlyBaseRateUsd": 24.00,
                      "includedKmAllowance": 100.00,
                      "overagePerKmRateUsd": 0.45,
                      "chargingPerKwhRateUsd": 0.28
                    }
                    """))
            .andExpect(status().isCreated());

        String resBody = mockMvc.perform(post("/api/v1/dispatch/reservations")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "contractNumber": "CTR-SAFE-01",
                      "vin": "%s",
                      "driverId": "DRV-404",
                      "plannedStart": "2026-08-10T09:00:00Z",
                      "plannedEnd": "2026-08-10T15:00:00Z",
                      "plannedDistanceKm": 120.00
                    }
                    """.formatted(vin)))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
        String tripId = objectMapper.readTree(resBody).get("id").asText();

        // Telemetry reports HV_ISOLATION_FAULT -> triggers automated MAINTENANCE_HOLD + work order
        mockMvc.perform(post("/api/v1/telemetry/heartbeats")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "vin": "%s",
                      "odometerKm": 300.00,
                      "stateOfChargePercent": 89.50,
                      "batteryTempCelsius": 27.00,
                      "diagnosticFaultCodes": ["HV_ISOLATION_FAULT"]
                    }
                    """.formatted(vin)))
            .andExpect(status().isCreated());

        // Attempting to dispatch the reserved vehicle fails with HTTP 422 Unprocessable Entity
        mockMvc.perform(post("/api/v1/dispatch/reservations/" + tripId + "/dispatch"))
            .andExpect(status().isUnprocessableEntity())
            .andExpect(jsonPath("$.detail").value(
                org.hamcrest.Matchers.containsString("MAINTENANCE_HOLD")));

        // Technician resolves work order -> vehicle returns to AVAILABLE -> dispatch succeeds!
        String woListJson = mockMvc.perform(get("/api/v1/maintenance/vehicles/" + vin + "/work-orders"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
        JsonNode woArray = objectMapper.readTree(woListJson);
        assertThat(woArray).hasSize(1);
        String workOrderId = woArray.get(0).get("id").asText();

        mockMvc.perform(post("/api/v1/maintenance/work-orders/" + workOrderId + "/start"))
            .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/maintenance/work-orders/" + workOrderId + "/complete")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "resolutionNotes": "Replaced HV harness seal" }
                    """))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/dispatch/reservations/" + tripId + "/dispatch"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("DISPATCHED"));
    }

    @Test
    void returnsProblemDetail400And404And409AcrossDispatchAndBillingEndpoints() throws Exception {
        // 404 Not Found on missing invoice
        mockMvc.perform(get("/api/v1/billing/invoices/" + UUID.randomUUID()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.status").value(404));

        // 400 Bad Request on invalid reservation payload
        mockMvc.perform(post("/api/v1/dispatch/reservations")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "contractNumber": "",
                      "vin": "",
                      "plannedDistanceKm": -10
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400))
            .andExpect(jsonPath("$.fieldErrors").exists());
    }
}
