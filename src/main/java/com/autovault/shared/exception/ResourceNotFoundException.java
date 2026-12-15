package com.autovault.shared.exception;

public class ResourceNotFoundException extends DomainException {

    public ResourceNotFoundException(String resourceType, Object identifier) {
        super("%s not found: %s".formatted(resourceType, identifier));
    }

    public ResourceNotFoundException(String message) {
        super(message);
    }
}
