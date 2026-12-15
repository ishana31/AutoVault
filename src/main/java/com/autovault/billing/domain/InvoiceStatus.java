package com.autovault.billing.domain;

import com.autovault.shared.exception.InvalidStateTransitionException;

public enum InvoiceStatus {
    DRAFT,
    ISSUED,
    PAID,
    DISPUTED;

    public boolean canTransitionTo(InvoiceStatus target) {
        if (target == null) {
            return false;
        }
        return switch (this) {
            case DRAFT -> target == ISSUED;
            case ISSUED -> target == PAID || target == DISPUTED;
            case DISPUTED -> target == ISSUED || target == PAID;
            case PAID -> false;
        };
    }

    public void assertTransitionAllowed(InvoiceStatus target) {
        if (!canTransitionTo(target)) {
            throw new InvalidStateTransitionException(
                "Invoice", this.name(), target == null ? "null" : target.name());
        }
    }
}
