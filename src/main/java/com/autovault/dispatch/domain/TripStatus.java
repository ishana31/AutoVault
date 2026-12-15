package com.autovault.dispatch.domain;

import com.autovault.shared.exception.InvalidStateTransitionException;

public enum TripStatus {
    REQUESTED,
    RESERVED,
    DISPATCHED,
    COMPLETED,
    CANCELLED;

    public boolean canTransitionTo(TripStatus target) {
        if (target == null) {
            return false;
        }
        return switch (this) {
            case REQUESTED -> target == RESERVED || target == CANCELLED;
            case RESERVED -> target == DISPATCHED || target == CANCELLED;
            case DISPATCHED -> target == COMPLETED;
            case COMPLETED, CANCELLED -> false;
        };
    }

    public void assertTransitionAllowed(TripStatus target) {
        if (!canTransitionTo(target)) {
            throw new InvalidStateTransitionException(
                "TripReservation", this.name(), target == null ? "null" : target.name());
        }
    }
}
