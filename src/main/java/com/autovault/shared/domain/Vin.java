package com.autovault.shared.domain;

import com.autovault.shared.exception.DomainRuleViolationException;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/**
 * Immutable Vehicle Identification Number (VIN) enforced against ISO-3779 length,
 * character alphabet (excluding I, O, Q), and Modulo-11 check-digit rules at position 9.
 */
public record Vin(@JsonValue String value) {

    private static final int VIN_LENGTH = 17;
    private static final int CHECK_DIGIT_INDEX = 8;
    private static final int[] POSITION_WEIGHTS = {
        8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2
    };

    public Vin {
        if (value == null || value.isBlank()) {
            throw new DomainRuleViolationException("VIN must not be blank");
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (normalized.length() != VIN_LENGTH) {
            throw new DomainRuleViolationException(
                "VIN must be exactly 17 characters, got " + normalized.length());
        }
        validateAllowedCharacters(normalized);
        char expectedCheckDigit = computeCheckDigit(normalized);
        char actualCheckDigit = normalized.charAt(CHECK_DIGIT_INDEX);
        if (actualCheckDigit != expectedCheckDigit) {
            throw new DomainRuleViolationException(
                "Invalid ISO-3779 VIN check digit for '%s': expected '%c' at position 9, found '%c'"
                    .formatted(normalized, expectedCheckDigit, actualCheckDigit));
        }
        value = normalized;
    }

    @JsonCreator
    public static Vin of(String raw) {
        return new Vin(raw);
    }

    public static char computeCheckDigit(String normalized17CharCandidate) {
        if (normalized17CharCandidate == null || normalized17CharCandidate.length() != VIN_LENGTH) {
            throw new DomainRuleViolationException("Candidate VIN must be 17 characters to compute check digit");
        }
        String upper = normalized17CharCandidate.toUpperCase(Locale.ROOT);
        validateAllowedCharacters(upper);
        int weightedSum = 0;
        for (int i = 0; i < VIN_LENGTH; i++) {
            if (i == CHECK_DIGIT_INDEX) {
                continue;
            }
            weightedSum += transliterate(upper.charAt(i)) * POSITION_WEIGHTS[i];
        }
        int remainder = weightedSum % 11;
        return remainder == 10 ? 'X' : (char) ('0' + remainder);
    }

    public static Vin fromTemplateWithComputedCheckDigit(String candidate17Chars) {
        if (candidate17Chars == null || candidate17Chars.trim().length() != VIN_LENGTH) {
            throw new DomainRuleViolationException("Template VIN must be 17 characters");
        }
        String normalized = candidate17Chars.trim().toUpperCase(Locale.ROOT);
        String sanitized = normalized.substring(0, CHECK_DIGIT_INDEX) + '0'
            + normalized.substring(CHECK_DIGIT_INDEX + 1);
        char check = computeCheckDigit(sanitized);
        return new Vin(normalized.substring(0, CHECK_DIGIT_INDEX) + check
            + normalized.substring(CHECK_DIGIT_INDEX + 1));
    }

    public String worldManufacturerIdentifier() {
        return value.substring(0, 3);
    }

    private static void validateAllowedCharacters(String vin) {
        for (int i = 0; i < vin.length(); i++) {
            char ch = vin.charAt(i);
            if (ch == 'I' || ch == 'O' || ch == 'Q') {
                throw new DomainRuleViolationException(
                    "VIN contains forbidden character '%c' at position %d (ISO-3779 forbids I, O, Q)"
                        .formatted(ch, i + 1));
            }
            boolean validDigit = ch >= '0' && ch <= '9';
            boolean validAlpha = ch >= 'A' && ch <= 'Z';
            if (!validDigit && !validAlpha) {
                throw new DomainRuleViolationException(
                    "VIN contains illegal non-alphanumeric character '%c' at position %d"
                        .formatted(ch, i + 1));
            }
        }
    }

    private static int transliterate(char ch) {
        if (ch >= '0' && ch <= '9') {
            return ch - '0';
        }
        return switch (ch) {
            case 'A', 'J' -> 1;
            case 'B', 'K', 'S' -> 2;
            case 'C', 'L', 'T' -> 3;
            case 'D', 'M', 'U' -> 4;
            case 'E', 'N', 'V' -> 5;
            case 'F', 'W' -> 6;
            case 'G', 'P', 'X' -> 7;
            case 'H', 'Y' -> 8;
            case 'R', 'Z' -> 9;
            default -> throw new DomainRuleViolationException("Unsupported VIN character: " + ch);
        };
    }

    @Override
    public String toString() {
        return value;
    }
}
