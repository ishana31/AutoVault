package com.autovault.maintenance.domain;

import com.autovault.shared.exception.InvalidStateTransitionException;

public enum WorkOrderStatus {
    OPEN,
    IN_PROGRESS,
    COMPLETED;

    public boolean canTransitionTo(WorkOrderStatus target) {
        if (target == null) {
            return false;
        }
        return switch (this) {
            case OPEN -> target == IN_PROGRESS;
            case IN_PROGRESS -> target == COMPLETED;
            case COMPLETED -> false;
        };
    }

    public void assertTransitionAllowed(WorkOrderStatus target) {
        if (!canTransitionTo(target)) {
            throw new InvalidStateTransitionException(
                "WorkOrder", this.name(), target == null ? "null" : target.name());
        }
    }
}
