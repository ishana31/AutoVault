package com.autovault.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autovault.shared.exception.DomainRuleViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VinTest {

    @Test
    void acceptsValidIso3779VinsAndNormalizesCase() {
        Vin canonicalOnes = Vin.of("11111111111111111");
        Vin lowerWithTrim = Vin.of("  5yj3e1ea2kf317000  ");
        Vin checkDigitX = Vin.of("5YJ3E1EAXKF317004");

        assertThat(canonicalOnes.value()).isEqualTo("11111111111111111");
        assertThat(lowerWithTrim.value()).isEqualTo("5YJ3E1EA2KF317000");
        assertThat(lowerWithTrim.worldManufacturerIdentifier()).isEqualTo("5YJ");
        assertThat(checkDigitX.value()).isEqualTo("5YJ3E1EAXKF317004");
    }

    @Test
    void rejectsWrongCheckDigitAtPositionNine() {
        assertThatThrownBy(() -> Vin.of("5YJ3E1EA7KF317000"))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("expected '2' at position 9, found '7'");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "5YJ3E1EA2KF31700I",
        "5YJ3E1EA2KF31700O",
        "5YJ3E1EA2KF31700Q"
    })
    void rejectsForbiddenCharactersIAndOAndQ(String forbiddenVin) {
        assertThatThrownBy(() -> Vin.of(forbiddenVin))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("ISO-3779 forbids I, O, Q");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "SHORTVIN123", "111111111111111111", "5YJ3E1EA2KF3170-0"})
    void rejectsInvalidLengthsOrPunctuation(String invalidVin) {
        assertThatThrownBy(() -> Vin.of(invalidVin))
            .isInstanceOf(DomainRuleViolationException.class);
    }

    @Test
    void computesValidCheckDigitFromTemplate() {
        Vin generated = Vin.fromTemplateWithComputedCheckDigit("7SAYGDEE0PF100250");

        assertThat(generated.value()).hasSize(17);
        assertThat(Vin.computeCheckDigit(generated.value())).isEqualTo(generated.value().charAt(8));
    }
}
