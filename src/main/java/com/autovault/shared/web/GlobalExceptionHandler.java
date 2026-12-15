package com.autovault.shared.web;

import com.autovault.shared.exception.DomainRuleViolationException;
import com.autovault.shared.exception.InvalidStateTransitionException;
import com.autovault.shared.exception.ResourceConflictException;
import com.autovault.shared.exception.ResourceNotFoundException;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(ResourceNotFoundException.class)
    public ProblemDetail handleNotFound(ResourceNotFoundException ex) {
        return buildProblemDetail(
            HttpStatus.NOT_FOUND,
            "Resource Not Found",
            ex.getMessage(),
            "https://autovault.io/problems/not-found");
    }

    @ExceptionHandler({InvalidStateTransitionException.class, ResourceConflictException.class})
    public ProblemDetail handleConflict(RuntimeException ex) {
        return buildProblemDetail(
            HttpStatus.CONFLICT,
            "State or Resource Conflict",
            ex.getMessage(),
            "https://autovault.io/problems/conflict");
    }

    @ExceptionHandler(DomainRuleViolationException.class)
    public ProblemDetail handleDomainRuleViolation(DomainRuleViolationException ex) {
        return buildProblemDetail(
            HttpStatus.UNPROCESSABLE_ENTITY,
            "Domain Rule Violation",
            ex.getMessage(),
            "https://autovault.io/problems/domain-rule-violation");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidationErrors(MethodArgumentNotValidException ex) {
        ProblemDetail problem = buildProblemDetail(
            HttpStatus.BAD_REQUEST,
            "Request Validation Failed",
            "One or more request fields failed bean validation",
            "https://autovault.io/problems/validation-error");
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage());
        }
        problem.setProperty("fieldErrors", fieldErrors);
        return problem;
    }

    @ExceptionHandler({ConstraintViolationException.class, IllegalArgumentException.class})
    public ProblemDetail handleBadRequest(RuntimeException ex) {
        return buildProblemDetail(
            HttpStatus.BAD_REQUEST,
            "Invalid Request Parameter",
            ex.getMessage(),
            "https://autovault.io/problems/bad-request");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleUnreadablePayload(HttpMessageNotReadableException ex) {
        Throwable root = ex.getMostSpecificCause();
        if (root instanceof DomainRuleViolationException domainEx) {
            return handleDomainRuleViolation(domainEx);
        }
        return buildProblemDetail(
            HttpStatus.BAD_REQUEST,
            "Malformed Request Payload",
            root != null ? root.getMessage() : ex.getMessage(),
            "https://autovault.io/problems/malformed-payload");
    }

    private ProblemDetail buildProblemDetail(
            HttpStatus status, String title, String detail, String typeUri) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setType(URI.create(typeUri));
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }
}
