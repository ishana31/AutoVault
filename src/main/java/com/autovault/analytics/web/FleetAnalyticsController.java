package com.autovault.analytics.web;

import com.autovault.analytics.service.FleetAnalyticsService;
import com.autovault.analytics.service.FleetAnalyticsService.FleetReadinessSnapshot;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/fleet/analytics")
public class FleetAnalyticsController {

    private final FleetAnalyticsService fleetAnalyticsService;

    public FleetAnalyticsController(FleetAnalyticsService fleetAnalyticsService) {
        this.fleetAnalyticsService = fleetAnalyticsService;
    }

    @GetMapping("/readiness")
    public FleetReadinessSnapshot getReadinessSnapshot() {
        return fleetAnalyticsService.computeReadinessSnapshot();
    }
}
