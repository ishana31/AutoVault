package com.autovault.inventory.domain;

import com.autovault.shared.exception.InvalidStateTransitionException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum VehicleLifecycleState {
    ONBOARDING,
    AVAILABLE,
    RESERVED,
    IN_TRANSIT,
    CHARGING,
    MAINTENANCE_HOLD,
    DECOMMISSIONED;

    private static final Map<VehicleLifecycleState, Set<VehicleLifecycleState>> ALLOWED_TRANSITIONS;

    static {
        Map<VehicleLifecycleState, Set<VehicleLifecycleState>> transitions =
            new EnumMap<>(VehicleLifecycleState.class);
        transitions.put(ONBOARDING, EnumSet.of(AVAILABLE, MAINTENANCE_HOLD, DECOMMISSIONED));
        transitions.put(AVAILABLE, EnumSet.of(RESERVED, CHARGING, MAINTENANCE_HOLD, DECOMMISSIONED));
        transitions.put(RESERVED, EnumSet.of(AVAILABLE, IN_TRANSIT, MAINTENANCE_HOLD));
        transitions.put(IN_TRANSIT, EnumSet.of(AVAILABLE, CHARGING, MAINTENANCE_HOLD));
        transitions.put(CHARGING, EnumSet.of(AVAILABLE, MAINTENANCE_HOLD));
        transitions.put(MAINTENANCE_HOLD, EnumSet.of(AVAILABLE, CHARGING, DECOMMISSIONED));
        transitions.put(DECOMMISSIONED, EnumSet.noneOf(VehicleLifecycleState.class));
        ALLOWED_TRANSITIONS = Map.copyOf(transitions);
    }

    public boolean canTransitionTo(VehicleLifecycleState target) {
        if (target == null) {
            return false;
        }
        return ALLOWED_TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }

    public void assertTransitionAllowed(VehicleLifecycleState target) {
        if (!canTransitionTo(target)) {
            throw new InvalidStateTransitionException("Vehicle", this.name(),
                target == null ? "null" : target.name());
        }
    }
}
