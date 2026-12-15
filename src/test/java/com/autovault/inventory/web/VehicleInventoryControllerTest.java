package com.autovault.inventory.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
class VehicleInventoryControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void registersActivatesAndQueriesVehicleWhileEnforcingRestErrorCodes() throws Exception {
        String validPayload = """
            {
              "vin": "5YJ3E1EA2KF317000",
              "model": "Tesla Model 3 Long Range",
              "vehicleClass": "COMPACT",
              "batteryCapacityKwh": 75.00,
              "efficiencyKmPerKwh": 6.20,
              "initialOdometerKm": 25.00
            }
            """;

        mockMvc.perform(post("/api/v1/vehicles")
                .contentType(MediaType.APPLICATION_JSON)
                .content(validPayload))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.vin").value("5YJ3E1EA2KF317000"))
            .andExpect(jsonPath("$.status").value("ONBOARDING"))
            .andExpect(jsonPath("$.fullChargeRangeKm").value(465.0));

        // Duplicate VIN -> 409 Conflict
        mockMvc.perform(post("/api/v1/vehicles")
                .contentType(MediaType.APPLICATION_JSON)
                .content(validPayload))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.status").value(409));

        // Illegal state transition ONBOARDING -> IN_TRANSIT -> 409 Conflict
        mockMvc.perform(post("/api/v1/vehicles/5YJ3E1EA2KF317000/transitions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "targetState": "IN_TRANSIT" }
                    """))
            .andExpect(status().isConflict());

        // Activate ONBOARDING -> AVAILABLE -> 200 OK
        mockMvc.perform(post("/api/v1/vehicles/5YJ3E1EA2KF317000/activate"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("AVAILABLE"));

        // Unknown valid VIN -> 404 Not Found
        mockMvc.perform(get("/api/v1/vehicles/11111111111111111"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void returns400OnMissingFieldsAnd422OnInvalidVinCheckDigit() throws Exception {
        mockMvc.perform(post("/api/v1/vehicles")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "vin": "",
                      "model": "",
                      "batteryCapacityKwh": -5
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.fieldErrors").exists());

        mockMvc.perform(post("/api/v1/vehicles")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "vin": "5YJ3E1EA7KF317000",
                      "model": "Tesla Model 3",
                      "vehicleClass": "COMPACT",
                      "batteryCapacityKwh": 75.00,
                      "efficiencyKmPerKwh": 6.20,
                      "initialOdometerKm": 0.00
                    }
                    """))
            .andExpect(status().isUnprocessableEntity())
            .andExpect(jsonPath("$.detail").value(
                "Invalid ISO-3779 VIN check digit for '5YJ3E1EA7KF317000': expected '2' at position 9, found '7'"));
    }
}
