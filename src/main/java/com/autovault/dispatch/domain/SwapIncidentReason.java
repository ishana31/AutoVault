package com.autovault.dispatch.domain;

public enum SwapIncidentReason {
    MECHANICAL_FAULT,
    BATTERY_DEPLETION,
    THERMAL_ALERT,
    DRIVER_DAMAGE;

    public boolean isDriverFault() {
        return this == DRIVER_DAMAGE;
    }

    public boolean qualifiesForSlaDisruptionCredit() {
        return this != DRIVER_DAMAGE;
    }
}
