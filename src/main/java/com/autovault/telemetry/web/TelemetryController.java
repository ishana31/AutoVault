package com.autovault.telemetry.web;

import com.autovault.shared.domain.Vin;
import com.autovault.telemetry.api.dto.IngestTelemetryRequest;
import com.autovault.telemetry.api.dto.TelemetrySnapshotResponse;
import com.autovault.telemetry.service.TelemetryIngestionService;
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
@RequestMapping("/api/v1/telemetry")
public class TelemetryController {

    private final TelemetryIngestionService telemetryService;

    public TelemetryController(TelemetryIngestionService telemetryService) {
        this.telemetryService = telemetryService;
    }

    @PostMapping("/heartbeats")
    @ResponseStatus(HttpStatus.CREATED)
    public TelemetrySnapshotResponse ingestHeartbeat(@Valid @RequestBody IngestTelemetryRequest request) {
        return TelemetrySnapshotResponse.from(telemetryService.ingestHeartbeat(request));
    }

    @GetMapping("/vehicles/{vin}/latest")
    public TelemetrySnapshotResponse getLatestSnapshot(@PathVariable String vin) {
        return TelemetrySnapshotResponse.from(telemetryService.getLatestSnapshot(Vin.of(vin)));
    }
}
