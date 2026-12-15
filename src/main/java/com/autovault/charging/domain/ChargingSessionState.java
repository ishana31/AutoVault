package com.autovault.charging.domain;

import com.autovault.shared.exception.InvalidStateTransitionException;

public enum ChargingSessionState {
    PLUGGED_IN,
    CHARGING,
    COMPLETED;

    public boolean canTransitionTo(ChargingSessionState target) {
        if (target == null) {
            return false;
        }
        return switch (this) {
            case PLUGGED_IN -> target == CHARGING || target == COMPLETED;
            case CHARGING -> target == COMPLETED;
            case COMPLETED -> false;
        };
    }

    public void assertTransitionAllowed(ChargingSessionState target) {
        if (!canTransitionTo(target)) {
            throw new InvalidStateTransitionException(
                "ChargingSession", this.name(), target == null ? "null" : target.name());
        }
    }
}
