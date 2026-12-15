package com.autovault.shared.exception;

public class InvalidStateTransitionException extends DomainException {

    public InvalidStateTransitionException(String entityType, String currentState, String targetState) {
        super("Illegal %s state transition from %s to %s".formatted(entityType, currentState, targetState));
    }

    public InvalidStateTransitionException(String message) {
        super(message);
    }
}
